package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdevice.util.WireGuardInterface;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.networkdiscovery.service.RouterApiLoginResolver;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Checks every router's internet source once a minute (BE-26; owner decision 18 Oct: every
 * router, every minute, a light check). Runs on threads of its own, not on the shared
 * scheduler, so a silent router cannot hold up other jobs.
 * <p>
 * One cycle reads the WireGuard peers once ({@code wg show dump}) and the RADIUS activity of every
 * router once (one query). Only routers whose tunnel is up are logged in to for the router's own
 * view (route, WAN link, pings, WAN traffic), at most {@link #PROBE_THREADS} at a time, each within
 * {@link #PROBE_TIMEOUT_MS}. Every result is stored (14 days) under the router's company;
 * a change of status is logged.
 * </p>
 * Off with {@code uplink.enabled=false}, and off whenever scheduled jobs are off
 * ({@code ibs.scheduling.enabled=false}, as on copies of production data).
 */
@Slf4j
@Service
public class RouterUplinkCollector {

    static final int PROBE_THREADS = 4;
    static final int PROBE_TIMEOUT_MS = 8_000;
    /** probe_error of a check whose login to the router failed; the contact panel looks for it. */
    static final String LOGIN_FAILED = "the router's API could not be reached or logged in to";
    private static final String ACTOR = "job:router-uplink";

    private final NetworkRouterRepository routerRepository;
    private final WireGuardInterface wireGuard;
    private final MikrotikClientManager clientManager;
    private final TenantRunner tenantRunner;
    private final UplinkStore store;
    private final IspLookup ispLookup;
    private final Clock clock;

    private final boolean enabled;
    private final long intervalMs;

    private final Map<Long, String> lastStatus = new ConcurrentHashMap<>();
    private final Map<Long, Instant> lastPrune = new ConcurrentHashMap<>();
    private ScheduledExecutorService ticker;
    private ExecutorService probes;

    @org.springframework.beans.factory.annotation.Autowired
    public RouterUplinkCollector(NetworkRouterRepository routerRepository, WireGuardInterface wireGuard,
                                 MikrotikClientManager clientManager, TenantRunner tenantRunner, UplinkStore store,
                                 IspLookup ispLookup,
                                 @Value("${uplink.enabled:${UPLINK_ENABLED:true}}") boolean uplinkEnabled,
                                 @Value("${ibs.scheduling.enabled:true}") boolean schedulingEnabled,
                                 @Value("${uplink.interval-ms:60000}") long intervalMs) {
        this(routerRepository, wireGuard, clientManager, tenantRunner, store, ispLookup, Clock.systemUTC(),
                uplinkEnabled && schedulingEnabled, intervalMs);
    }

    RouterUplinkCollector(NetworkRouterRepository routerRepository, WireGuardInterface wireGuard,
                          MikrotikClientManager clientManager, TenantRunner tenantRunner, UplinkStore store,
                          IspLookup ispLookup, Clock clock, boolean enabled, long intervalMs) {
        this.routerRepository = routerRepository;
        this.wireGuard = wireGuard;
        this.clientManager = clientManager;
        this.tenantRunner = tenantRunner;
        this.store = store;
        this.ispLookup = ispLookup;
        this.clock = clock;
        this.enabled = enabled;
        this.intervalMs = intervalMs;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!enabled) {
            log.info("[UPLINK] router uplink checks are off");
            return;
        }
        AtomicInteger n = new AtomicInteger();
        ticker = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "uplink-ticker"));
        probes = Executors.newFixedThreadPool(PROBE_THREADS, r -> daemon(r, "uplink-probe-" + n.incrementAndGet()));
        ticker.scheduleWithFixedDelay(this::cycleSafely, 45_000, intervalMs, TimeUnit.MILLISECONDS);
        log.info("[UPLINK] router uplink checks every {} s", intervalMs / 1000);
    }

    @PreDestroy
    public void stop() {
        if (ticker != null) ticker.shutdownNow();
        if (probes != null) probes.shutdownNow();
    }

    private void cycleSafely() {
        try {
            cycle();
        } catch (RuntimeException e) {
            log.warn("[UPLINK] check cycle failed: {}", e.getMessage());
        }
    }

    /**
     * A router that carries a site's internet: not retired, reachable by some address, and not a
     * customer's own device. Discovery files customer equipment (CPE) under the routers too, with
     * router_role CPE; on 19 Oct one showed on the panel as "Not checked".
     */
    static boolean isSiteRouter(NetworkRouter r) {
        return !"RETIRED".equalsIgnoreCase(r.getNodeStatus())
                && !"CPE".equalsIgnoreCase(r.getRouterRole())
                && RouterApiLoginResolver.connectHost(r) != null;
    }

    /** One pass over every router; returns the checks made (for tests and logging). */
    List<UplinkStore.Check> cycle() {
        List<NetworkRouter> routers = tenantRunner.callAsPlatform(ACTOR, () -> routerRepository.findAll().stream()
                .filter(RouterUplinkCollector::isSiteRouter)
                .toList());
        Map<String, WireGuardInterface.PeerStatus> peers = readPeers();
        Map<String, UplinkStore.RadiusActivity> radius = tenantRunner.callAsPlatform(ACTOR, store::radiusByNas);

        List<Future<UplinkStore.Check>> pending = new ArrayList<>();
        for (NetworkRouter router : routers) {
            pending.add(probes.submit(() -> check(router, peers, radius, "AUTO", null)));
        }
        List<UplinkStore.Check> done = new ArrayList<>();
        for (Future<UplinkStore.Check> f : pending) {
            try {
                UplinkStore.Check c = f.get(PROBE_TIMEOUT_MS * 3L, TimeUnit.MILLISECONDS);
                if (c != null) done.add(c);
            } catch (Exception e) {
                f.cancel(true);
                log.debug("[UPLINK] a router check did not finish: {}", e.getMessage());
            }
        }
        return done;
    }

    static final Duration MANUAL_COOLDOWN = Duration.ofSeconds(15);
    private final Map<Long, java.util.concurrent.CompletableFuture<UplinkStore.Check>> manual = new ConcurrentHashMap<>();

    /**
     * "Check now" for one router, run on a thread of its own (no request connection is held
     * while the router answers) and waited for. Presses within {@link #MANUAL_COOLDOWN} of a
     * finished check, or while one is under way, get that check's result.
     * The caller has already checked that the user may see this router.
     */
    public UplinkStore.Check checkNow(long routerId, String requestedBy) {
        java.util.concurrent.CompletableFuture<UplinkStore.Check> mine = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<UplinkStore.Check> current = manual.compute(routerId, (id, old) -> {
            if (old != null && !old.isDone()) return old;
            if (old != null && !old.isCompletedExceptionally()) {
                UplinkStore.Check last = old.getNow(null);
                if (last != null && last.checkedAt().plus(MANUAL_COOLDOWN).isAfter(clock.instant())) return old;
            }
            return mine;
        });
        if (current == mine) {
            Runnable work = () -> {
                try {
                    NetworkRouter router = tenantRunner.callAsPlatform(ACTOR,
                            () -> routerRepository.findById(routerId).orElse(null));
                    if (router == null) {
                        mine.completeExceptionally(new IllegalArgumentException("Router " + routerId + " not found"));
                        return;
                    }
                    Map<String, UplinkStore.RadiusActivity> radius = tenantRunner.callAsPlatform(ACTOR, store::radiusByNas);
                    mine.complete(check(router, readPeers(), radius, "MANUAL", requestedBy));
                } catch (RuntimeException e) {
                    mine.completeExceptionally(e);
                }
            };
            if (probes != null) probes.execute(work); else new Thread(work, "uplink-manual").start();
        }
        try {
            return current.get(PROBE_TIMEOUT_MS * 4L, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (java.util.concurrent.TimeoutException e) {
            throw new IllegalStateException("The check did not finish in time; the next automatic check will show the result");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while checking the router", e);
        }
    }

    private Map<String, WireGuardInterface.PeerStatus> readPeers() {
        try {
            return wireGuard.peerStatus();
        } catch (RuntimeException e) {
            log.warn("[UPLINK] WireGuard peers not readable: {}", e.getMessage());
            return Map.of();
        }
    }

    UplinkStore.Check check(NetworkRouter router, Map<String, WireGuardInterface.PeerStatus> peers,
                            Map<String, UplinkStore.RadiusActivity> radius, String kind, String requestedBy) {
        Instant now = clock.instant();
        String tunnelIp = RouterApiLoginResolver.connectHost(router);
        WireGuardInterface.PeerStatus peer = peers.get(tunnelIp);
        Duration handshakeAge = peer == null || peer.latestHandshake() == null
                ? null : Duration.between(peer.latestHandshake(), now);
        UplinkStore.RadiusActivity activity = radius.get(tunnelIp);
        Duration radiusAge = activity == null ? null : activity.age();
        int online = activity == null ? 0 : activity.online();

        boolean tunnelUp = handshakeAge != null && handshakeAge.compareTo(UplinkVerdict.TUNNEL_SILENT_AFTER) <= 0;
        UplinkVerdict.RouterView view = null;
        String probeError = null;
        if (tunnelUp || peer == null) {
            RouterUplinkProbe.Reading reading = probe(router, tunnelIp);
            if (reading != null) {
                view = reading.view();
                probeError = reading.notes().isEmpty() ? null : String.join("; ", reading.notes());
            } else {
                probeError = LOGIN_FAILED;
            }
        }
        String publicIp = peer == null ? null : peer.endpointIp();
        Integer endpointPort = peer == null ? null : peer.endpointPort();
        UplinkVerdict.Window window = view == null ? null : window(router, now, view, publicIp, endpointPort);
        UplinkVerdict.Result verdict = UplinkVerdict.decide(peer != null, handshakeAge, radiusAge, online, view, window);

        UplinkStore.Check check = new UplinkStore.Check(router.getIdxno(), router.getName(), router.getCompanyId(),
                now, kind, requestedBy, verdict.status().name(), verdict.reason(), tunnelIp, publicIp,
                ispLookup.providerOf(publicIp), seconds(handshakeAge), seconds(radiusAge), online,
                view == null ? null : view.defaultRouteOk(), view == null ? null : view.wanRunning(),
                view == null ? null : view.pingLossPct(), view == null ? null : view.pingAvgMs(),
                view == null ? null : view.wanRxBps(), view == null ? null : view.wanTxBps(), probeError,
                view == null ? null : view.pingSent(), view == null ? null : view.pingJitterMs(), endpointPort,
                view == null ? null : view.uplinkInterface(),
                view == null || view.wanList() == null ? null : String.join(",", view.wanList()),
                window == null ? null : window.lossPct(), window == null ? null : window.avgMs(),
                window == null ? null : window.baselineMs(), window == null ? null : window.reconnects(),
                null, null);
        save(router, check);
        logChange(router, verdict);
        return check;
    }

    /**
     * The stored checks of the verdict's window plus this one. Null when they cannot be read: the
     * latest check then decides alone, as before the window existed.
     */
    private UplinkVerdict.Window window(NetworkRouter router, Instant now, UplinkVerdict.RouterView view,
                                        String publicIp, Integer endpointPort) {
        try {
            long id = router.getIdxno();
            List<UplinkWindow.Sample> samples = new ArrayList<>(tenantRunner.callAsPlatform(ACTOR,
                    () -> store.recent(id, now.minus(UplinkVerdict.WINDOW))));
            samples.add(new UplinkWindow.Sample(now, view.pingSent(), view.pingLossPct(), view.pingAvgMs(),
                    publicIp, endpointPort));
            return UplinkWindow.of(samples, baseline(id, now));
        } catch (RuntimeException e) {
            log.debug("[UPLINK] window of {} not read: {}", router.getName(), e.getMessage());
            return null;
        }
    }

    static final Duration BASELINE_REFRESH = Duration.ofHours(1);

    private record Baseline(Integer ms, Instant at) {
    }

    private final Map<Long, Baseline> baselines = new ConcurrentHashMap<>();

    /** The router's quiet-time latency, worked out again once an hour (a week of checks moves slowly). */
    private Integer baseline(long routerId, Instant now) {
        Baseline known = baselines.get(routerId);
        if (known != null && known.at().plus(BASELINE_REFRESH).isAfter(now)) {
            return known.ms();
        }
        Integer ms = tenantRunner.callAsPlatform(ACTOR, () -> store.baselineMs(routerId));
        baselines.put(routerId, new Baseline(ms, now));
        return ms;
    }

    private RouterUplinkProbe.Reading probe(NetworkRouter router, String host) {
        if (router.getRouterPassword() == null || router.getRouterPassword().isBlank()) {
            return null;
        }
        int port = router.getApiPort() != null ? router.getApiPort() : 8728;
        try (MikrotikConnection conn = clientManager.openConnectionWithTimeout(
                host, port, router.getRouterUsername(), router.getRouterPassword(), PROBE_TIMEOUT_MS)) {
            return RouterUplinkProbe.read(conn);
        } catch (Exception e) {
            log.debug("[UPLINK] {} could not be logged in to: {}", router.getName(), e.getMessage());
            return null;
        }
    }

    private void save(NetworkRouter router, UplinkStore.Check check) {
        try {
            java.util.UUID tenant = tenantRunner.tenantIdOf(router.getCompanyId());
            if (tenant == null) {
                return;
            }
            tenantRunner.runForTenant(tenant, ACTOR, () -> {
                store.record(check);
                Instant last = lastPrune.get(router.getIdxno());
                if (last == null || last.isBefore(check.checkedAt().minus(Duration.ofHours(1)))) {
                    store.prune(router.getIdxno());
                    lastPrune.put(router.getIdxno(), check.checkedAt());
                }
            });
        } catch (RuntimeException e) {
            log.warn("[UPLINK] could not record the check of {}: {}", router.getName(), e.getMessage());
        }
    }

    private void logChange(NetworkRouter router, UplinkVerdict.Result verdict) {
        String before = lastStatus.put(router.getIdxno(), verdict.status().name());
        if (before != null && !before.equals(verdict.status().name())) {
            if (verdict.status() == UplinkVerdict.Status.UP) {
                log.info("[UPLINK] {} ({}) {} -> UP: {}", router.getName(), router.getCompanyId(), before, verdict.reason());
            } else {
                log.warn("[UPLINK] {} ({}) {} -> {}: {}", router.getName(), router.getCompanyId(), before,
                        verdict.status(), verdict.reason());
            }
        }
    }

    private static Integer seconds(Duration d) {
        return d == null ? null : (int) Math.min(Integer.MAX_VALUE, Math.max(0, d.toSeconds()));
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }
}
