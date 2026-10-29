package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.network.uplink.UplinkVerdict.RouterView;
import com.ikonex.ibs_api.network.uplink.UplinkVerdict.Status;
import com.ikonex.ibs_api.network.uplink.UplinkVerdict.Window;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UplinkVerdictTest {

    private static final Duration FRESH = Duration.ofSeconds(40);
    private static final RouterView HEALTHY = view(0, 45);

    private static RouterView view(Integer loss, Integer avg) {
        return new RouterView(true, true, loss, avg, 4_000_000L, 800_000L, "ether1", List.of("ether1"), 10, 3);
    }

    @Test
    void tukutaneOnTheEighteenth_tunnelAndRadiusSilent_isDown() {
        var r = UplinkVerdict.decide(true, Duration.ofSeconds(42_564), Duration.ofHours(12), 0, null, null);
        assertThat(r.status()).isEqualTo(Status.DOWN);
        assertThat(r.reason()).contains("tunnel silent for 11 h 49 min").contains("RADIUS silent for 12 h");
    }

    @Test
    void tunnelSilentButRadiusCurrent_isATunnelFault() {
        var r = UplinkVerdict.decide(true, Duration.ofMinutes(30), Duration.ofMinutes(3), 40, null, null);
        assertThat(r.status()).isEqualTo(Status.TUNNEL_FAULT);
        assertThat(r.reason()).startsWith("40 customers online");
    }

    @Test
    void aPeerThatNeverConnected_isDown() {
        var r = UplinkVerdict.decide(true, null, null, 0, null, null);
        assertThat(r.status()).isEqualTo(Status.DOWN);
        assertThat(r.reason()).contains("never connected");
    }

    @Test
    void healthyRouter_isUp() {
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 30, HEALTHY, null).status()).isEqualTo(Status.UP);
    }

    @Test
    void tunnelUpButTheRouterCouldNotBeChecked_isStillUp() {
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 30, null, null);
        assertThat(r.status()).isEqualTo(Status.UP);
        assertThat(r.reason()).contains("could not be run");
    }

    /** BEDAK-UJAMAA 2, 22 Oct 04:49: list on a dead ether1, internet on a VLAN, pings clean. */
    @Test
    void ujamaa2_wanListPortDownButPingsClean_isUp() {
        var view = new RouterView(true, false, 0, 12, 0L, 0L, "INTERNET_VLAN_2755", List.of("ether1"), 10, 1);
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 24, view, new Window(15, 0, 7, 6, 0));
        assertThat(r.status()).isEqualTo(Status.UP);
    }

    /** A quiet site moves almost nothing: the old "under 0.1 Mbps" rule called that poor. */
    @Test
    void littleTrafficWithCustomersOn_isNotAVerdict() {
        var view = new RouterView(true, true, 0, 60, 40_000L, 20_000L, "ether1", List.of("ether1"), 10, 4);
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 12, view, null).status()).isEqualTo(Status.UP);
    }

    /** ADRINOLD-WESTLANDS, 21 Oct 21:00: about 12% of pings lost, 179 ms against 24 ms at night. */
    @Test
    void adrinoldEvening_lossAndQueueing_isPoor() {
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 23, view(0, 150), new Window(15, 12, 179, 24, 0));
        assertThat(r.status()).isEqualTo(Status.DEGRADED);
        assertThat(r.reason()).contains("179 ms against 24 ms").contains("last 15 min");
    }

    /** ADRINOLD-WESTLANDS, 20 Oct 14:00: 98 ms against 24 ms, a few pings lost. */
    @Test
    void adrinoldAfternoon_queueing_isSlow() {
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 19, view(0, 98), new Window(15, 2, 98, 24, 0));
        assertThat(r.status()).isEqualTo(Status.SLOW);
        assertThat(r.reason()).startsWith("Internet slow: pings take 98 ms");
    }

    /** BEDAK-UJAMAA 2, 22 Oct 20:00, 70 customers: fiber at 49 ms against 6 ms is a full line. */
    @Test
    void fiberQueueing_isJudgedAgainstItsOwnBaseline() {
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 70, view(0, 49), new Window(15, 3, 49, 6, 0));
        assertThat(r.status()).isEqualTo(Status.SLOW);
        var starlinkSame = UplinkVerdict.decide(true, FRESH, FRESH, 20, view(0, 49), new Window(15, 0, 49, 28, 0));
        assertThat(starlinkSame.status()).isEqualTo(Status.UP);
    }

    @Test
    void lossOverTheWindow_isSlowThenPoor() {
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 9, HEALTHY, new Window(15, 5, 30, 28, 0)).status())
                .isEqualTo(Status.SLOW);
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 9, HEALTHY, new Window(15, 16, 30, 28, 0)).reason())
                .startsWith("Internet unreliable: 16% of pings lost");
    }

    @Test
    void reconnectsInTheWindow_arePoor() {
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 9, HEALTHY, new Window(15, 0, 30, 28, 2));
        assertThat(r.status()).isEqualTo(Status.DEGRADED);
        assertThat(r.reason()).contains("re-established 2 times");
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 9, HEALTHY, new Window(15, 0, 30, 28, 1)).status())
                .isEqualTo(Status.UP);
    }

    /** One unlucky burst no longer flips the verdict when the window is clean. */
    @Test
    void oneBadCheckInACleanWindow_isUp() {
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 9, view(66, 40), new Window(15, 2, 30, 28, 0));
        assertThat(r.status()).isEqualTo(Status.UP);
        assertThat(r.reason()).contains("2% loss, 30 ms");
    }

    @Test
    void withoutABaseline_latencyIsNotJudged() {
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 9, HEALTHY, new Window(15, 0, 300, null, 0)).status())
                .isEqualTo(Status.UP);
    }

    @Test
    void tooFewChecksInTheWindow_theLatestDecidesAlone() {
        var w = new Window(UplinkVerdict.MIN_WINDOW_CHECKS - 1, 30, 300, 24, 0);
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5, view(0, 45), w).status()).isEqualTo(Status.UP);
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5, view(66, 300), w).reason()).contains("66% of pings lost");
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5, view(0, 1_800), w).reason()).contains("1800 ms");
    }

    @Test
    void noInternetNow_isPoorWhateverTheWindow() {
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 5, view(100, null), new Window(15, 7, 30, 28, 0));
        assertThat(r.reason()).contains("every ping was lost");
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5,
                new RouterView(false, true, 0, 30, null, null, null, List.of(), 10, 2), null).status())
                .isEqualTo(Status.DEGRADED);
    }

    @Test
    void unreadablePartsDoNotCountAgainstTheRouter() {
        var partial = new RouterView(null, null, null, null, null, null, null, null, null, null);
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 20, partial, null).status()).isEqualTo(Status.UP);
    }

    @Test
    void routerNotOnTheTunnel_isJudgedByRadius() {
        assertThat(UplinkVerdict.decide(false, null, FRESH, 9, null, null).status()).isEqualTo(Status.UP);
        assertThat(UplinkVerdict.decide(false, null, null, 0, null, null).status()).isEqualTo(Status.UNKNOWN);
    }

    @Test
    void handshakeJustInsideTheWindow_countsAsUp() {
        var r = UplinkVerdict.decide(true, UplinkVerdict.TUNNEL_SILENT_AFTER, FRESH, 3, HEALTHY, null);
        assertThat(r.status()).isEqualTo(Status.UP);
    }
}
