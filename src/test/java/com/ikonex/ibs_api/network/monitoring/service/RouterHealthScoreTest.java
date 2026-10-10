package com.ikonex.ibs_api.network.monitoring.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RouterHealthScoreTest {

    @Test
    void healthyRouterScoresFull() {
        Map<String, Object> health = RouterOverviewService.health(null, 100.0, 15, 16, 5, 40, 0);
        assertEquals(100, health.get("score"));
        assertEquals("GOOD", health.get("band"));
        assertTrue(((List<?>) health.get("deductions")).isEmpty());
    }

    @Test
    void routerNotAnsweringScoresZero() {
        Map<String, Object> health = RouterOverviewService.health("not answering", 100.0, 15, 16, 5, 40, 0);
        assertEquals(0, health.get("score"));
        assertEquals("POOR", health.get("band"));
    }

    @Test
    void eachReadingOutsideItsRangeIsListed() {
        // 99.29% uptime -> 1 point; latency 239 ms -> 5; loss 3% -> 5: the reference router's 88-ish
        Map<String, Object> health = RouterOverviewService.health(null, 99.29, 15, 16, 5, 239, 3);
        assertEquals(89, health.get("score"));
        assertEquals("GOOD", health.get("band"));
        assertEquals(3, ((List<?>) health.get("deductions")).size());
    }

    @Test
    void uptimeDeductionIsCapped() {
        Map<String, Object> health = RouterOverviewService.health(null, 10.0, 95, 95, 95, 400, 50);
        // uptime 40 (capped) + cpu 20 + memory 15 + disk 10 + latency 10 + loss 15 = 110
        assertEquals(0, health.get("score"));
    }

    @Test
    void missingReadingsCostNothing() {
        Map<String, Object> health = RouterOverviewService.health(null, null, null, null, null, null, null);
        assertEquals(100, health.get("score"));
    }
}
