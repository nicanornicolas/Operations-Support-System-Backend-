package com.ikonex.ibs_api.session.service;

import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.session.repository.LiveSessionKpiRow;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Live-session KPIs for the dashboards (operations cockpit, admin dashboard, analytics), kept for
 * {@link #FRESH_FOR}. Each dashboard used to run the full live-session query on every load; RADIUS
 * reports sessions only every few minutes, so 15 s old figures lose nothing.
 * <p>
 * The key includes the caller's tenant binding as well as the requested company and station: row
 * security decides which rows a query sees, so figures computed for one binding are never served
 * to another. A caller with no binding is not cached at all.
 * </p>
 * <p>
 * One computation per key at a time, run on its own thread and connection, and a reading up to
 * {@link #SERVE_STALE_FOR} old is served at once while it is refreshed in the background. Before,
 * every load after 15 s ran the query itself: on 19 Oct runs took up to 28 s, the loads that came
 * in meanwhile each started another, and the dashboards timed out ("Request timed out").
 * </p>
 */
@Slf4j
@Component
public class LiveSessionKpiCache {

    static final Duration FRESH_FOR = Duration.ofSeconds(15);
    static final Duration SERVE_STALE_FOR = Duration.ofMinutes(5);
    private static final int MAX_ENTRIES = 500;

    record Key(TenantContext.Scope scope, UUID tenantId, UUID investorId, String legacyCompanyCode,
               String companyId, String stationId) {
    }

    private record Entry(LiveSessionKpiRow kpis, Instant readAt) {
    }

    private final LiveSessionRepository repository;
    private final Clock clock;
    private final Executor loader;
    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();
    private final Map<Key, CompletableFuture<LiveSessionKpiRow>> loading = new ConcurrentHashMap<>();

    @Autowired
    public LiveSessionKpiCache(LiveSessionRepository repository) {
        this(repository, Clock.systemUTC(), Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "live-kpi-loader");
            thread.setDaemon(true);
            return thread;
        }));
    }

    LiveSessionKpiCache(LiveSessionRepository repository, Clock clock, Executor loader) {
        this.repository = repository;
        this.clock = clock;
        this.loader = loader;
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
        CompletableFuture<LiveSessionKpiRow> load = load(key, b);
        if (hit != null && hit.readAt().plus(SERVE_STALE_FOR).isAfter(now)) {
            return hit.kpis();
        }
        return await(load);
    }

    /** Starts the computation for this key unless one is already under way, and returns it. */
    private CompletableFuture<LiveSessionKpiRow> load(Key key, TenantContext.Binding binding) {
        CompletableFuture<LiveSessionKpiRow> mine = new CompletableFuture<>();
        CompletableFuture<LiveSessionKpiRow> running = loading.putIfAbsent(key, mine);
        if (running != null) {
            return running;
        }
        loader.execute(() -> {
            TenantContext.Binding previous = TenantContext.current().orElse(null);
            TenantContext.bind(binding);
            try {
                LiveSessionKpiRow kpis = repository.getLiveSessionKpis(key.companyId(), key.stationId());
                store(key, kpis);
                loading.remove(key, mine);
                mine.complete(kpis);
            } catch (RuntimeException e) {
                log.warn("Live session figures could not be read (company={}): {}", key.companyId(), e.getMessage());
                loading.remove(key, mine);
                mine.completeExceptionally(e);
            } finally {
                TenantContext.bind(previous);
            }
        });
        return mine;
    }

    private void store(Key key, LiveSessionKpiRow kpis) {
        Instant now = clock.instant();
        if (entries.size() >= MAX_ENTRIES) {
            entries.values().removeIf(e -> !e.readAt().plus(SERVE_STALE_FOR).isAfter(now));
        }
        entries.put(key, new Entry(kpis, now));
    }

    private static LiveSessionKpiRow await(CompletableFuture<LiveSessionKpiRow> load) {
        try {
            return load.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading the live session figures", e);
        } catch (ExecutionException | CompletionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        }
    }
}
