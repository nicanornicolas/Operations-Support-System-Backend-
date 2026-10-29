package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.network.uplink.UplinkWindow.Sample;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The verdict's window, and the drift line, from stored checks. */
class UplinkWindowTest {

    private static final Instant NOW = Instant.parse("2026-10-21T18:00:00Z");

    private static Sample ping(int minutesAgo, Integer sent, Integer loss, Integer avg) {
        return new Sample(NOW.minusSeconds(minutesAgo * 60L), sent, loss, avg, "129.222.147.162", 41000);
    }

    @Test
    void lossIsPooledOverEveryPingSent() {
        // 10 pings, 3 lost; a legacy check of 3, 1 lost; a check with no ping does not count
        var w = UplinkWindow.of(List.of(ping(3, 10, 30, 100), ping(2, null, 33, 40), ping(1, null, null, null)), 28);
        assertThat(w.checks()).isEqualTo(2);
        assertThat(w.lossPct()).isEqualTo(31); // 4 of 13
        assertThat(w.avgMs()).isEqualTo(87); // (7 x 100 + 2 x 40) / 9 replies
        assertThat(w.baselineMs()).isEqualTo(28);
    }

    /** ADRINOLD-WESTLANDS 21 Oct 21:00 EAT as stored: 21 of 55 checks lost 1 or 2 of 3 pings. */
    @Test
    void adrinoldEveningAsStored() {
        List<Sample> samples = new ArrayList<>();
        for (int m = 15; m >= 1; m--) {
            samples.add(ping(m, null, m % 3 == 0 ? 33 : m % 7 == 0 ? 66 : 0, 179));
        }
        var w = UplinkWindow.of(samples, 24);
        assertThat(w.lossPct()).isGreaterThanOrEqualTo(UplinkVerdict.SLOW_LOSS_PCT);
        assertThat(UplinkVerdict.decide(true, java.time.Duration.ofSeconds(30), java.time.Duration.ofSeconds(30), 23,
                null, w).status()).isEqualTo(UplinkVerdict.Status.UP); // no router view: not judged on pings
        var view = new UplinkVerdict.RouterView(true, true, 0, 179, null, null, "ether1", List.of(), 10, 20);
        assertThat(UplinkVerdict.decide(true, java.time.Duration.ofSeconds(30), java.time.Duration.ofSeconds(30), 23,
                view, w).status()).isEqualTo(UplinkVerdict.Status.DEGRADED);
    }

    @Test
    void reconnectsAreEndpointChanges() {
        var w = UplinkWindow.of(List.of(
                new Sample(NOW.minusSeconds(600), 10, 0, 30, "129.222.147.170", 41000),
                new Sample(NOW.minusSeconds(540), 10, 0, 30, "129.222.147.170", 52011),
                new Sample(NOW.minusSeconds(480), 10, 0, 30, null, null),
                new Sample(NOW.minusSeconds(420), 10, 0, 30, "129.222.147.162", 13370),
                new Sample(NOW.minusSeconds(360), 10, 0, 30, "129.222.147.162", 13370)), null);
        assertThat(w.reconnects()).isEqualTo(2);
    }

    @Test
    void storedChecksBeforeThePortWasKeptDoNotCountAsReconnects() {
        var w = UplinkWindow.of(List.of(
                new Sample(NOW.minusSeconds(600), null, 0, 30, "129.222.147.170", null),
                new Sample(NOW.minusSeconds(60), 10, 0, 30, "129.222.147.162", 13370)), null);
        assertThat(w.reconnects()).isZero();
    }

    @Test
    void anEmptyWindowHasNoFigures() {
        var w = UplinkWindow.of(List.of(), 20);
        assertThat(w.checks()).isZero();
        assertThat(w.lossPct()).isNull();
        assertThat(w.avgMs()).isNull();
    }

    private static UplinkStore.Check check(String uplink, String wanList) {
        return new UplinkStore.Check(7, "BEDAK-UJAMAA 2", "CMP-BDK-001", NOW, "AUTO", null, "UP", "reason",
                "10.8.16.10", "102.215.79.141", "Icon Fiber", 30, 30, 24, true, true, 0, 12, 1L, 1L, null,
                10, 1, 5000, uplink, wanList, 0, 7, 6, 0, null, null);
    }

    @Test
    void driftWhenTheListMissesTheRealUplink() {
        var stale = check("INTERNET_VLAN_2755", "ether1");
        assertThat(stale.wanListMissesUplink()).isTrue();
        assertThat(stale.drift()).contains("leaves by INTERNET_VLAN_2755").contains("holds ether1")
                .contains("interface=\"INTERNET_VLAN_2755\"");

        assertThat(check("pppoe-out1", "ether1,pppoe-out1").drift()).isNull();
        assertThat(check("ether1", "").drift()).contains("No \"ibs-wan\" list");
        assertThat(check("ether1", "").wanListMissesUplink()).isFalse();
        assertThat(check(null, "ether1").drift()).isNull();
        assertThat(check("ether1", null).drift()).isNull();
    }
}
