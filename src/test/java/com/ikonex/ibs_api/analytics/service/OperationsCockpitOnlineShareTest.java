package com.ikonex.ibs_api.analytics.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The cockpit's online percentage compares PPPoE with PPPoE only, never hotspot sessions. */
class OperationsCockpitOnlineShareTest {

    @Test
    void sharesPppoeOnlineOverActivePppoeSubscriptions() {
        assertEquals(50.0, OperationsCockpitService.pppoeOnlineShare(1, 2));
        assertEquals(33.3, OperationsCockpitService.pppoeOnlineShare(1, 3));
    }

    @Test
    void neverExceedsAFullShare() {
        // Accounts still connected just after their subscription lapsed
        assertEquals(100.0, OperationsCockpitService.pppoeOnlineShare(41, 1));
    }

    @Test
    void noActiveSubscriptionsMeansNoShare() {
        assertEquals(0.0, OperationsCockpitService.pppoeOnlineShare(0, 0));
        assertEquals(0.0, OperationsCockpitService.pppoeOnlineShare(3, 0));
    }

    @Test
    void revenueChangeComparesLikeWithLike() {
        assertEquals(-50.0, OperationsCockpitService.changePercent(500, 1000));
        assertEquals(25.0, OperationsCockpitService.changePercent(1250, 1000));
    }

    @Test
    void noRevenueToCompareWithIsNoComparison() {
        org.junit.jupiter.api.Assertions.assertNull(OperationsCockpitService.changePercent(925, 0));
    }
}
