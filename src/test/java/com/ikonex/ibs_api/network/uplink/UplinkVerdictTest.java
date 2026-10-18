package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.network.uplink.UplinkVerdict.RouterView;
import com.ikonex.ibs_api.network.uplink.UplinkVerdict.Status;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class UplinkVerdictTest {

    private static final Duration FRESH = Duration.ofSeconds(40);
    private static final RouterView HEALTHY = new RouterView(true, true, 0, 45, 4_000_000L, 800_000L);

    @Test
    void tukutaneOnTheEighteenth_tunnelAndRadiusSilent_isDown() {
        var r = UplinkVerdict.decide(true, Duration.ofSeconds(42_564), Duration.ofHours(12), 0, null);
        assertThat(r.status()).isEqualTo(Status.DOWN);
        assertThat(r.reason()).contains("tunnel silent for 11 h 49 min").contains("RADIUS silent for 12 h");
    }

    @Test
    void tunnelSilentButRadiusCurrent_isATunnelFault() {
        var r = UplinkVerdict.decide(true, Duration.ofMinutes(30), Duration.ofMinutes(3), 40, null);
        assertThat(r.status()).isEqualTo(Status.TUNNEL_FAULT);
        assertThat(r.reason()).startsWith("40 customers online");
    }

    @Test
    void aPeerThatNeverConnected_isDown() {
        var r = UplinkVerdict.decide(true, null, null, 0, null);
        assertThat(r.status()).isEqualTo(Status.DOWN);
        assertThat(r.reason()).contains("never connected");
    }

    @Test
    void healthyRouter_isUp() {
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 30, HEALTHY).status()).isEqualTo(Status.UP);
    }

    @Test
    void tunnelUpButTheRouterCouldNotBeChecked_isStillUp() {
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 30, null);
        assertThat(r.status()).isEqualTo(Status.UP);
        assertThat(r.reason()).contains("could not be run");
    }

    @Test
    void starlinkCrawling_underPointOneMbpsWithCustomersOn_isDegraded() {
        var view = new RouterView(true, true, 0, 60, 40_000L, 20_000L);
        var r = UplinkVerdict.decide(true, FRESH, FRESH, 12, view);
        assertThat(r.status()).isEqualTo(Status.DEGRADED);
        assertThat(r.reason()).contains("under 0.1 Mbps with 12 customers");
    }

    @Test
    void littleTrafficWithFewCustomers_isNormal() {
        var view = new RouterView(true, true, 0, 60, 40_000L, 20_000L);
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 2, view).status()).isEqualTo(Status.UP);
    }

    @Test
    void lostOrSlowPings_areDegraded() {
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5, new RouterView(true, true, 100, null, null, null)).reason())
                .contains("every ping was lost");
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5, new RouterView(true, true, 66, 300, null, null)).reason())
                .contains("66% of pings lost");
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5, new RouterView(true, true, 0, 1_800, null, null)).reason())
                .contains("1800 ms");
    }

    @Test
    void noDefaultRouteOrWanDown_isDegraded() {
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5, new RouterView(false, true, 0, 30, null, null)).status())
                .isEqualTo(Status.DEGRADED);
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 5, new RouterView(true, false, 0, 30, null, null)).reason())
                .contains("WAN");
    }

    @Test
    void unreadablePartsDoNotCountAgainstTheRouter() {
        var partial = new RouterView(null, null, null, null, null, null);
        assertThat(UplinkVerdict.decide(true, FRESH, FRESH, 20, partial).status()).isEqualTo(Status.UP);
    }

    @Test
    void routerNotOnTheTunnel_isJudgedByRadius() {
        assertThat(UplinkVerdict.decide(false, null, FRESH, 9, null).status()).isEqualTo(Status.UP);
        assertThat(UplinkVerdict.decide(false, null, null, 0, null).status()).isEqualTo(Status.UNKNOWN);
    }

    @Test
    void handshakeJustInsideTheWindow_countsAsUp() {
        var r = UplinkVerdict.decide(true, UplinkVerdict.TUNNEL_SILENT_AFTER, FRESH, 3, HEALTHY);
        assertThat(r.status()).isEqualTo(Status.UP);
    }
}
