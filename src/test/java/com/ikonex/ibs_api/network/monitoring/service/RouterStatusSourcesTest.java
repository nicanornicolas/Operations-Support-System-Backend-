package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A router with no readings is explained, not scored as broken. */
class RouterStatusSourcesTest {

    private static NetworkRouter router(String password, String authenticationStatus) {
        NetworkRouter router = new NetworkRouter();
        router.setRouterUsername("ibs");
        router.setRouterPassword(password);
        router.setAuthenticationStatus(authenticationStatus);
        return router;
    }

    @Test
    void saysWhyNoReadingsAreCollected() {
        assertTrue(RouterOverviewService.telemetryNote(router(null, "AUTHENTICATED"), null).contains("no API login stored"));
        assertTrue(RouterOverviewService.telemetryNote(router("enc", "PENDING"), null).contains("status PENDING"));
        assertTrue(RouterOverviewService.telemetryNote(router("enc", "AUTHENTICATED"), null).contains("No reading has been taken yet"));
        assertTrue(RouterOverviewService.telemetryNote(router("enc", "AUTHENTICATED"), Map.of()).contains("No reading in the last 3 minutes"));
    }

    @Test
    void aRouterOnlineWithoutReadingsHasNoScoreRatherThanZero() {
        Map<String, Object> health = RouterOverviewService.unscored(null);
        assertNull(health.get("score"));
        assertEquals("UNKNOWN", health.get("band"));
    }
}
