package com.ikonex.ibs_api.session.service;

import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.session.repository.LiveSessionKpiRow;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Live-session KPIs for the dashboards (operations cockpit, admin dashboard, analytics), kept for
 * {@link #FRESH_FOR}. Each dashboard used to run the full live-session query on every load; RADIUS
 * reports sessions only every few minutes, so 15 s old figures lose nothing.
 * <p>
 * The key includes the caller's tenant binding as well as the requested company and station: row
 * security decides which rows a query sees, so figures computed for one binding are never served
 * to another. A caller with no binding is not cached at all.
 * </p>
 */
@Component
public class LiveSessionKpiCache {

    static final Duration FRESH_FOR = Duration.ofSeconds(15);
    private static final int MAX_ENTRIES = 500;

    record Key(TenantContext.Scope scope, UUID tenantId, UUID investorId, String legacyCompanyCode,
               String companyId, String stationId) {
    }

    private record Entry(LiveSessionKpiRow kpis, Instant readAt) {
    }

    private final LiveSessionRepository repository;
    private final Clock clock;
    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();

    @Autowired
    public LiveSessionKpiCache(LiveSessionRepository repository) {
        this(repository, Clock.systemUTC());
    }

    LiveSessionKpiCache(LiveSessionRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public LiveSessionKpiRow get(String companyId, String stationId) {
        Optional<TenantContext.Binding> binding = TenantContext.current();
        if (binding.isEmpty()) {
            return repository.getLiveSessionKpis(companyId, stationId);
        }
        TenantContext.Binding b = binding.get();
        Key key = new Key(b.scope(), b.tenantId(), b.investorId(), b.legacyCompanyCode(), companyId, stationId);
        Instant now = clock.instant();
        Entry hit = entries.get(key);
        if (hit != null && hit.readAt().plus(FRESH_FOR).isAfter(now)) {
            return hit.kpis();
        }
        LiveSessionKpiRow kpis = repository.getLiveSessionKpis(companyId, stationId);
        if (entries.size() >= MAX_ENTRIES) {
            entries.values().removeIf(e -> !e.readAt().plus(FRESH_FOR).isAfter(now));
        }
        entries.put(key, new Entry(kpis, now));
        return kpis;
    }
}
