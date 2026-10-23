package com.ikonex.ibs_api.network.lanwatch;

import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LanWatchScannerClockTest {

    private final MikrotikConnection conn = mock(MikrotikConnection.class);
    private final NetworkRouter router = mock(NetworkRouter.class);
    private final LanWatchScanner scanner = new LanWatchScanner(null, null, null, null);

    LanWatchScannerClockTest() throws IOException {
        ReflectionTestUtils.setField(scanner, "fixRouterClock", true);
        ReflectionTestUtils.setField(scanner, "clockToleranceSeconds", 120);
        when(router.getName()).thenReturn("ADRINOLD-WESTLANDS");
        when(conn.executeCommand(anyString(), any(String[].class))).thenReturn(List.of());
        when(conn.executeCommand(anyString())).thenReturn(List.of());
    }

    @Test
    void aSlowClockIsSetAndTheTimeServersGivenByAddress() throws IOException {
        routerSays(Instant.now().minusSeconds(4 * 3600 + 57 * 60), "waiting");
        when(conn.executeCommand("/system/ntp/client/servers/print"))
                .thenReturn(List.of(record(".id", "*1", "address", "0.ke.pool.ntp.org")));

        LanWatchScanner.ClockCheck check = scanner.checkClock(conn, router);

        assertTrue(check.corrected());
        assertTrue(check.offsetSeconds() < -17_000);
        assertEquals("waiting", check.ntpStatus());
        verify(conn).executeCommand(eq("/system/clock/set"), startsWith("=date="), startsWith("=time="));
        verify(conn).executeCommand("/system/ntp/client/servers/remove", "=.id=*1");
        verify(conn).executeCommand("/system/ntp/client/servers/add", "=address=162.159.200.1");
        verify(conn).executeCommand("/system/ntp/client/servers/add", "=address=162.159.200.123");
        verify(conn).executeCommand("/system/ntp/client/set", "=enabled=yes", "=mode=unicast");
    }

    @Test
    void aSlowClockWithAWorkingTimeServerIsSetButTheServersAreLeftAlone() throws IOException {
        routerSays(Instant.now().minusSeconds(600), "synchronized");

        assertTrue(scanner.checkClock(conn, router).corrected());
        verify(conn, never()).executeCommand(eq("/system/ntp/client/servers/add"), any(String[].class));
    }

    @Test
    void aRightClockIsNotTouched() throws IOException {
        routerSays(Instant.now(), "waiting");

        LanWatchScanner.ClockCheck check = scanner.checkClock(conn, router);

        assertFalse(check.corrected());
        assertTrue(Math.abs(check.offsetSeconds()) <= 2);
        verify(conn, never()).executeCommand(eq("/system/clock/set"), any(String[].class));
    }

    @Test
    void correctionCanBeSwitchedOff() throws IOException {
        ReflectionTestUtils.setField(scanner, "fixRouterClock", false);
        routerSays(Instant.now().minusSeconds(4 * 3600), "waiting");

        LanWatchScanner.ClockCheck check = scanner.checkClock(conn, router);

        assertFalse(check.corrected());
        assertTrue(check.offsetSeconds() < -14_000);
        verify(conn, never()).executeCommand(eq("/system/clock/set"), any(String[].class));
    }

    private void routerSays(Instant routerTime, String ntpStatus) throws IOException {
        LocalDateTime local = LocalDateTime.ofInstant(routerTime, ZoneOffset.ofHours(3));
        when(conn.executeCommand("/system/clock/print")).thenReturn(List.of(record(
                "date", local.toLocalDate().toString(),
                "time", local.format(DateTimeFormatter.ofPattern("HH:mm:ss")),
                "gmt-offset", "+03:00")));
        when(conn.executeCommand("/system/ntp/client/print"))
                .thenReturn(List.of(record("enabled", "true", "status", ntpStatus)));
    }

    private static Map<String, String> record(String... keyValues) {
        Map<String, String> map = new java.util.HashMap<>();
        map.put(".reply", "!re");
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}
