package com.ikonex.ibs_api.network.lanwatch;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Figures from ADRINOLD-WESTLANDS on 2026-10-23: "ntp change time 10:16:43 => 15:13:39". */
class RouterClockTest {

    /** 15:13:39 in Nairobi. */
    private static final Instant NOW = Instant.parse("2026-10-23T12:13:39Z");

    @Test
    void adrinoldWasFourHoursFiftySevenMinutesSlow() {
        RouterClock.Reading reading = RouterClock.read(
                Map.of("time", "10:16:43", "date", "2026-10-23", "gmt-offset", "+03:00"), NOW);
        assertEquals(-(4 * 3600 + 56 * 60 + 56), reading.offsetSeconds());
        assertTrue(RouterClock.wrong(reading, 120));
        assertEquals("4 h 56 min slow", RouterClock.describe(reading.offsetSeconds()));
    }

    @Test
    void aFewSecondsOffIsRight() {
        RouterClock.Reading reading = RouterClock.read(
                Map.of("time", "15:13:41", "date", "2026-10-23", "gmt-offset", "+03:00"), NOW);
        assertEquals(2, reading.offsetSeconds());
        assertFalse(RouterClock.wrong(reading, 120));
        assertEquals("on time", RouterClock.describe(reading.offsetSeconds()));
    }

    @Test
    void readsRouterOs6DatesAndOffsetsInSeconds() {
        RouterClock.Reading reading = RouterClock.read(
                Map.of("time", "15:20:39", "date", "oct/23/2026", "gmt-offset", "10800"), NOW);
        assertEquals(7 * 60, reading.offsetSeconds());
        assertTrue(reading.oldDateFormat());
        assertEquals("7 min fast", RouterClock.describe(reading.offsetSeconds()));
    }

    @Test
    void aRouterStillIn1970IsWrong() {
        RouterClock.Reading reading = RouterClock.read(
                Map.of("time", "00:47:00", "date", "1970-01-02", "gmt-offset", "+00:00"), NOW);
        assertTrue(RouterClock.wrong(reading, 120));
    }

    @Test
    void anUnreadableReplyIsUnknownNotWrong() {
        assertNull(RouterClock.read(Map.of("time", "10:16:43"), NOW));
        assertNull(RouterClock.read(Map.of("time", "soon", "date", "2026-10-23", "gmt-offset", "+03:00"), NOW));
        assertNull(RouterClock.read(null, NOW));
        assertFalse(RouterClock.wrong(null, 120));
    }

    @Test
    void setsTheRouterInItsOwnLocalTimeAndDateFormat() {
        assertArrayEquals(new String[]{"=date=2026-10-23", "=time=15:13:39"},
                RouterClock.setCommandParams(new RouterClock.Reading(-17816, ZoneOffset.ofHours(3), false), NOW));
        assertArrayEquals(new String[]{"=date=oct/23/2026", "=time=12:13:39"},
                RouterClock.setCommandParams(new RouterClock.Reading(-17816, ZoneOffset.UTC, true), NOW));
    }

    @Test
    void ntpStatusAsTheRouterSaysIt() {
        assertEquals("waiting", RouterClock.ntpStatus(Map.of("enabled", "true", "status", "waiting")));
        assertEquals(RouterClock.NTP_DISABLED, RouterClock.ntpStatus(Map.of("enabled", "false")));
        assertNull(RouterClock.ntpStatus(null));
        assertTrue(RouterClock.synchronised("synchronized"));
        assertFalse(RouterClock.synchronised("waiting"));
        assertFalse(RouterClock.synchronised(null));
    }
}
