package com.ikonex.ibs_api.network.monitoring.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RouterOutageTrackerTest {

    @Test
    void readsUptimeAsTheApiReportsIt() {
        assertEquals(788_645L, RouterOutageTracker.parseUptimeSeconds("1w2d3h4m5s"));
        assertEquals(70L, RouterOutageTracker.parseUptimeSeconds("1m10s"));
        assertEquals(5L, RouterOutageTracker.parseUptimeSeconds("5s"));
    }

    @Test
    void readsUptimeAsTheTerminalShowsIt() {
        assertEquals(788_645L, RouterOutageTracker.parseUptimeSeconds("1w2d03:04:05"));
        assertEquals(3_723L, RouterOutageTracker.parseUptimeSeconds("01:02:03"));
    }

    @Test
    void unreadableUptimeIsUnknownNotZero() {
        assertNull(RouterOutageTracker.parseUptimeSeconds(""));
        assertNull(RouterOutageTracker.parseUptimeSeconds(null));
        assertNull(RouterOutageTracker.parseUptimeSeconds("n/a"));
    }
}
