package com.ikonex.ibs_api.provisioning.service;

import com.ikonex.ibs_api.provisioning.repository.NasRouterRawRow;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository.RouterOnline;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Sessions shown per router on the routers page. */
class NasRouterSessionCountTest {

    private static final Instant NOW = Instant.parse("2026-10-18T06:00:00Z");

    /** A router whose telemetry is stale and which left open RADIUS rows on its NAS address. */
    private static NasRouterRawRow silentRouterWithOpenRows(int openRows) {
        return new NasRouterRawRow(55L, 67L, "Beesmart K - Tukutane", "MIKROTIK", null, false, null,
                "10.8.16.7", null, null, 40, 56, openRows, null, null, null, null, null,
                LocalDateTime.of(2026, 10, 17, 21, 9), "CMP-BST-006", null);
    }

    @Test
    void aSilentRouterShowsNoSessionsWhenLiveCountsWereRead() {
        // Tukutane, 18 Oct: silent since 21:09, 96 open rows left behind, none online
        NasRouterRawRow raw = silentRouterWithOpenRows(96);
        RouterOnline live = NasRouterService.liveCount(Map.of(), 67L);

        assertThat(NasRouterService.activeSessions(raw, NOW, live)).isZero();
    }

    @Test
    void aRouterInTheLiveMapShowsItsLiveCount() {
        NasRouterRawRow raw = silentRouterWithOpenRows(96);
        RouterOnline live = NasRouterService.liveCount(Map.of(67L, new RouterOnline(12, 5, 7)), 67L);

        assertThat(NasRouterService.activeSessions(raw, NOW, live)).isEqualTo(12);
    }

    @Test
    void withoutLiveCountsTheOpenRowsAreTheFallback() {
        NasRouterRawRow raw = silentRouterWithOpenRows(96);

        assertThat(NasRouterService.activeSessions(raw, NOW, NasRouterService.liveCount(null, 67L))).isEqualTo(96);
    }

    @Test
    void aRouterWithoutADeviceRowKeepsTheFallback() {
        NasRouterRawRow raw = silentRouterWithOpenRows(5);

        assertThat(NasRouterService.liveCount(Map.of(), null)).isNull();
        assertThat(NasRouterService.activeSessions(raw, NOW, NasRouterService.liveCount(Map.of(), null))).isEqualTo(5);
    }
}
