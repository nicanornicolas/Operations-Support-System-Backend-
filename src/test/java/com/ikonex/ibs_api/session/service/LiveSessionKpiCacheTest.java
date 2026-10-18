package com.ikonex.ibs_api.session.service;

import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.session.repository.LiveSessionKpiRow;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LiveSessionKpiCacheTest {

    static class MovableClock extends Clock {
        Instant now = Instant.parse("2026-10-18T08:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private static final UUID BEESMART = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID BEDAK = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private final LiveSessionRepository repository = mock(LiveSessionRepository.class);
    private final MovableClock clock = new MovableClock();
    private final LiveSessionKpiCache cache = new LiveSessionKpiCache(repository, clock);

    private static LiveSessionKpiRow kpis(long connected) {
        return new LiveSessionKpiRow(connected, 0, 0, 0, 0, 0, 0, 0, "0", "0", "0");
    }

    private static void bindTenant(UUID tenant, String code) {
        TenantContext.bind(TenantContext.Binding.forLegacyCompanyCode(tenant, code));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void repeatedDashboardLoadsWithinFifteenSecondsRunTheQueryOnce() {
        bindTenant(BEESMART, "CMP-BSM-001");
        when(repository.getLiveSessionKpis("CMP-BSM-001", null)).thenReturn(kpis(10));

        cache.get("CMP-BSM-001", null);
        clock.now = clock.now.plusSeconds(14);
        LiveSessionKpiRow second = cache.get("CMP-BSM-001", null);

        assertThat(second.currentlyConnected()).isEqualTo(10);
        verify(repository, times(1)).getLiveSessionKpis("CMP-BSM-001", null);
    }

    @Test
    void afterFifteenSecondsTheQueryRunsAgain() {
        bindTenant(BEESMART, "CMP-BSM-001");
        when(repository.getLiveSessionKpis("CMP-BSM-001", null)).thenReturn(kpis(10), kpis(12));

        cache.get("CMP-BSM-001", null);
        clock.now = clock.now.plus(LiveSessionKpiCache.FRESH_FOR);

        assertThat(cache.get("CMP-BSM-001", null).currentlyConnected()).isEqualTo(12);
    }

    @Test
    void oneTenantsFiguresAreNeverServedToAnother() {
        when(repository.getLiveSessionKpis(null, null)).thenReturn(kpis(10), kpis(99));

        bindTenant(BEESMART, "CMP-BSM-001");
        cache.get(null, null);
        bindTenant(BEDAK, "CMP-BDK-001");
        LiveSessionKpiRow forBedak = cache.get(null, null);

        assertThat(forBedak.currentlyConnected()).isEqualTo(99);
        verify(repository, times(2)).getLiveSessionKpis(null, null);
    }

    @Test
    void platformScopeIsKeptApartFromTenantScope() {
        when(repository.getLiveSessionKpis(null, null)).thenReturn(kpis(400), kpis(10));

        TenantContext.bind(new TenantContext.Binding(null, TenantContext.Scope.PLATFORM, "sysadmin", null, null));
        assertThat(cache.get(null, null).currentlyConnected()).isEqualTo(400);
        bindTenant(BEESMART, "CMP-BSM-001");
        assertThat(cache.get(null, null).currentlyConnected()).isEqualTo(10);
    }

    @Test
    void differentCompanyOrStationIsADifferentEntry() {
        bindTenant(BEESMART, "CMP-BSM-001");
        when(repository.getLiveSessionKpis("CMP-BSM-001", null)).thenReturn(kpis(10));
        when(repository.getLiveSessionKpis("CMP-BSM-001", "2")).thenReturn(kpis(3));

        assertThat(cache.get("CMP-BSM-001", null).currentlyConnected()).isEqualTo(10);
        assertThat(cache.get("CMP-BSM-001", "2").currentlyConnected()).isEqualTo(3);
    }

    @Test
    void withoutABindingNothingIsCached() {
        when(repository.getLiveSessionKpis(null, null)).thenReturn(kpis(1));

        cache.get(null, null);
        cache.get(null, null);

        verify(repository, times(2)).getLiveSessionKpis(null, null);
    }

    @Test
    void staleEntriesAreDroppedWhenTheMapIsFull() {
        when(repository.getLiveSessionKpis(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(kpis(1));
        bindTenant(BEESMART, "CMP-BSM-001");
        for (int i = 0; i < 500; i++) {
            cache.get("C" + i, null);
        }
        clock.now = clock.now.plus(Duration.ofMinutes(1));
        cache.get("NEW", null);
        // the 500 stale entries were cleared, so asking for an old key queries again
        cache.get("C0", null);
        verify(repository, times(2)).getLiveSessionKpis("C0", null);
    }
}
