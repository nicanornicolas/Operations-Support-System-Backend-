package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.service.RouterApiLoginResolver;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.concurrent.DelegatingSecurityContextCallable;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * On-demand reads straight from a router over the RouterOS API, for the NAS &
 * Routers drawer: interfaces with live traffic rates, and who is online right now.
 * Unlike the telemetry snapshots these are not persisted.
 * <p>
 * A drawer polls every few seconds, and several people may watch the same router. So:
 * one read of a router is shared by everyone asking within {@code monitoring.live.share-ms}
 * (and a second request while a read is under way waits for it instead of logging in
 * again); and the request holds no database connection while it waits for the router: the
 * access check and the router's login are read on a short-lived thread of their own. Under
 * open-in-view a request keeps the connection it first used until it answers, so a slow
 * router used to hold a pooled connection for as long as it took to reply.
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RouterLiveService {

    private final RouterScopeGuard routerScopeGuard;
    private final RouterApiLoginResolver routerApiLoginResolver;
    private final MikrotikClientManager mikrotikClientManager;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final CustomerUserRepository customerUserRepository;

    @Value("${monitoring.live.share-ms:10000}")
    private long shareMillis = 10_000;

    private final Map<String, Shared> shared = new ConcurrentHashMap<>();

    /**
     * MT-20: routers someone has open are read again in the background every
     * {@code monitoring.live.refresh-ms}, for {@code monitoring.live.watch-ms} after the last
     * request, so a drawer's next poll gets a reading at once instead of waiting on the router. A
     * stored reading is served only while it is younger than {@code monitoring.live.serve-ms};
     * after that the request reads the router itself, as before, so a router that went silent is
     * never shown with old figures.
     */
    @Value("${monitoring.live.refresh-ms:10000}")
    private long refreshMillis = 10_000;
    @Value("${monitoring.live.watch-ms:120000}")
    private long watchMillis = 120_000;
    @Value("${monitoring.live.serve-ms:30000}")
    private long serveMillis = 30_000;
    @Value("${ibs.scheduling.enabled:true}")
    private boolean backgroundEnabled = true;

    private record Watched(Target target, long lastAskedAt) {
    }

    private record Stored(Object value, long readAt) {
    }

    private final Map<Long, Watched> watched = new ConcurrentHashMap<>();
    private final Map<String, Stored> stored = new ConcurrentHashMap<>();
    private java.util.concurrent.ScheduledExecutorService refresher;

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void startBackgroundRefresh() {
        if (!backgroundEnabled || refreshMillis <= 0) {
            return;
        }
        refresher = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "router-live-refresh");
            t.setDaemon(true);
            return t;
        });
        refresher.scheduleWithFixedDelay(this::refreshWatched, refreshMillis, refreshMillis,
                java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    @jakarta.annotation.PreDestroy
    public void stopBackgroundRefresh() {
        if (refresher != null) refresher.shutdownNow();
    }

    /** Reads every router asked about within the watch window; forgets the others. */
    void refreshWatched() {
        long now = System.currentTimeMillis();
        watched.entrySet().removeIf(e -> e.getValue().lastAskedAt() < now - watchMillis);
        stored.entrySet().removeIf(e -> e.getValue().readAt() < now - watchMillis);
        for (Watched w : watched.values()) {
            Target router = w.target();
            try {
                keep("interfaces:" + router.id(), sharedRead("interfaces:" + router.id(), () -> readInterfaces(router)));
            } catch (RuntimeException e) {
                log.debug("Background read of {} interfaces failed: {}", router.name(), e.getMessage());
            }
            try {
                keep("sessions:" + router.id(), sharedRead("sessions:" + router.id(), () -> readSessions(router)));
            } catch (RuntimeException e) {
                log.debug("Background read of {} sessions failed: {}", router.name(), e.getMessage());
            }
        }
    }

    private void keep(String key, Object value) {
        stored.put(key, new Stored(value, System.currentTimeMillis()));
    }

    /** The stored reading when it is young enough, else a read of the router (shared, see MT-19). */
    @SuppressWarnings("unchecked")
    private <T> T reading(Target router, String key, Supplier<T> read) {
        watched.put(router.id(), new Watched(router, System.currentTimeMillis()));
        Stored s = stored.get(key);
        if (s != null && s.readAt() > System.currentTimeMillis() - serveMillis) {
            return (T) s.value();
        }
        T value = sharedRead(key, read);
        keep(key, value);
        return value;
    }

    /** What a live read needs from the database, copied out so no entity outlives its thread. */
    private record Target(Long id, String name, String companyId, RouterApiLoginResolver.ApiLogin login) {
    }

    private record Shared(CompletableFuture<Object> answer, long freshUntil) {
    }

    private record InterfaceRead(List<Map<String, String>> rows, Map<String, Map<String, String>> rates) {
    }

    private record SessionRead(List<Map<String, String>> pppoe, List<Map<String, String>> hotspot) {
    }

    public List<Map<String, Object>> interfaces(Long routerIdxno) {
        Target router = target(routerIdxno);
        InterfaceRead read = reading(router, "interfaces:" + router.id(), () -> readInterfaces(router));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, String> row : read.rows()) {
            Map<String, String> rate = read.rates().getOrDefault(row.get("name"), Map.of());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", row.get("name"));
            item.put("type", row.get("type"));
            item.put("comment", row.get("comment"));
            item.put("macAddress", row.get("mac-address"));
            item.put("running", "true".equals(row.get("running")));
            item.put("disabled", "true".equals(row.get("disabled")));
            item.put("lastLinkUpTime", row.get("last-link-up-time"));
            item.put("rxBytes", parseLong(row.get("rx-byte")));
            item.put("txBytes", parseLong(row.get("tx-byte")));
            item.put("rxBitsPerSecond", parseLong(rate.get("rx-bits-per-second")));
            item.put("txBitsPerSecond", parseLong(rate.get("tx-bits-per-second")));
            result.add(item);
        }
        return result;
    }

    private InterfaceRead readInterfaces(Target router) {
        try (MikrotikConnection conn = open(router)) {
            List<Map<String, String>> rows = records(conn.executeCommand("/interface/print"));

            // One monitor-traffic sample for every running interface gives current bps.
            List<String> running = rows.stream()
                    .filter(r -> "true".equals(r.get("running")) && !"true".equals(r.get("disabled")))
                    .map(r -> r.get("name"))
                    .filter(n -> n != null && !n.isBlank())
                    .toList();
            Map<String, Map<String, String>> rates = Map.of();
            if (!running.isEmpty()) {
                try {
                    rates = records(conn.executeCommand("/interface/monitor-traffic",
                            "=interface=" + String.join(",", running), "=once="))
                            .stream()
                            .filter(r -> r.get("name") != null)
                            .collect(Collectors.toMap(r -> r.get("name"), Function.identity(), (a, b) -> a));
                } catch (Exception e) {
                    log.debug("monitor-traffic failed on router {}: {}", router.name(), e.getMessage());
                }
            }

            return new InterfaceRead(rows, rates);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }
    }

    public Map<String, Object> sessions(Long routerIdxno) {
        Target router = target(routerIdxno);
        SessionRead read = reading(router, "sessions:" + router.id(), () -> readSessions(router));
        List<Map<String, String>> pppoe = read.pppoe();
        List<Map<String, String>> hotspot = read.hotspot();

        // the database is used again only now, after the router has answered
        Map<String, CustomerUser> customersByPppoeUser = customersForPppoeUsers(router, pppoe);

        List<Map<String, Object>> pppoeRows = new ArrayList<>();
        for (Map<String, String> s : pppoe) {
            Map<String, Object> item = new LinkedHashMap<>();
            String username = s.get("name");
            item.put("username", username);
            item.put("address", s.get("address"));
            item.put("callerId", s.get("caller-id"));
            item.put("service", s.get("service"));
            item.put("uptime", s.get("uptime"));
            CustomerUser customer = customersByPppoeUser.get(username);
            item.put("customerId", customer != null ? customer.getIdxno() : null);
            item.put("customerName", customer != null ? displayName(customer) : null);
            item.put("customerPhone", customer != null ? customer.getPhoneNumber() : null);
            pppoeRows.add(item);
        }

        List<Map<String, Object>> hotspotRows = new ArrayList<>();
        for (Map<String, String> s : hotspot) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("username", s.get("user"));
            item.put("address", s.get("address"));
            item.put("macAddress", s.get("mac-address"));
            item.put("uptime", s.get("uptime"));
            item.put("loginBy", s.get("login-by"));
            item.put("bytesIn", parseLong(s.get("bytes-in")));
            item.put("bytesOut", parseLong(s.get("bytes-out")));
            hotspotRows.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pppoe", pppoeRows);
        result.put("hotspot", hotspotRows);
        return result;
    }

    private SessionRead readSessions(Target router) {
        try (MikrotikConnection conn = open(router)) {
            return new SessionRead(records(conn.executeCommand("/ppp/active/print")),
                    records(conn.executeCommand("/ip/hotspot/active/print")));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw unreachable(router, e);
        }
    }

    /** PPPoE usernames on this router resolved to billing customers of the router's company. */
    private Map<String, CustomerUser> customersForPppoeUsers(Target router, List<Map<String, String>> sessions) {
        List<String> usernames = sessions.stream().map(s -> s.get("name")).filter(n -> n != null && !n.isBlank()).toList();
        if (usernames.isEmpty()) return Map.of();
        List<PppoeAccount> accounts = pppoeAccountRepository.findByUsernameIn(usernames).stream()
                .filter(a -> router.companyId() == null || router.companyId().equalsIgnoreCase(a.getCompanyId()))
                .filter(a -> a.getCustomerIdxno() != null)
                .toList();
        Map<Long, CustomerUser> customers = customerUserRepository
                .findAllById(accounts.stream().map(PppoeAccount::getCustomerIdxno).distinct().toList())
                .stream()
                .collect(Collectors.toMap(CustomerUser::getIdxno, Function.identity()));
        Map<String, CustomerUser> result = new LinkedHashMap<>();
        for (PppoeAccount account : accounts) {
            CustomerUser customer = customers.get(account.getCustomerIdxno());
            if (customer != null) result.putIfAbsent(account.getUsername(), customer);
        }
        return result;
    }

    /** The caller may see this router (else 404) and its stored API login, read off the request's connection. */
    private Target target(Long routerIdxno) {
        return onOwnConnection(() -> {
            NetworkRouter router = routerScopeGuard.require(routerIdxno);
            RouterApiLoginResolver.ApiLogin login = routerApiLoginResolver.resolve(router)
                    .orElseThrow(() -> new ApiException(
                            "No RouterOS API login is stored for this router — re-run onboarding or add credentials",
                            HttpStatus.CONFLICT));
            return new Target(router.getIdxno(), router.getName(), router.getCompanyId(), login);
        });
    }

    /**
     * Runs database work on a short-lived thread with the caller's sign-in and company, so
     * the work's connection goes back to the pool as soon as it is done instead of staying
     * with the request until it answers.
     */
    public static <T> T onOwnConnection(Supplier<T> work) {
        TenantContext.Binding binding = TenantContext.current().orElse(null);
        Callable<T> bound = new DelegatingSecurityContextCallable<>(() -> {
            TenantContext.Binding previous = TenantContext.current().orElse(null);
            TenantContext.bind(binding);
            try {
                return work.get();
            } finally {
                TenantContext.bind(previous);
            }
        });
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            return thread.submit(bound).get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading the router's login", e);
        } finally {
            thread.shutdown();
        }
    }

    /**
     * One read of a router for everyone who asks within {@link #shareMillis}; a request that
     * arrives while a read is under way waits for that read. A failed read is not kept: the
     * waiting requests get its error and the next request tries again.
     */
    @SuppressWarnings("unchecked")
    private <T> T sharedRead(String key, Supplier<T> read) {
        long now = System.currentTimeMillis();
        CompletableFuture<Object> mine = new CompletableFuture<>();
        Shared fresh = new Shared(mine, Long.MAX_VALUE);
        Shared current = shared.compute(key, (k, old) ->
                old != null && (!old.answer().isDone() || old.freshUntil() > now) ? old : fresh);
        if (current == fresh) {
            try {
                T value = read.get();
                mine.complete(value);
                shared.replace(key, fresh, new Shared(mine, System.currentTimeMillis() + shareMillis));
                return value;
            } catch (RuntimeException e) {
                mine.completeExceptionally(e);
                shared.remove(key, fresh);
                throw e;
            }
        }
        try {
            return (T) current.answer().join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw e;
        }
    }

    private MikrotikConnection open(Target router) {
        RouterApiLoginResolver.ApiLogin login = router.login();
        return mikrotikClientManager.openConnectionPlaintext(login.host(), login.port(), login.username(), login.password());
    }

    private static ApiException unreachable(Target router, Exception e) {
        log.warn("Live read from router {} failed: {}", router.name(), e.getMessage());
        return new ApiException("Router " + router.name() + " did not answer over the RouterOS API: " + e.getMessage(),
                HttpStatus.BAD_GATEWAY);
    }

    private static List<Map<String, String>> records(List<Map<String, String>> reply) {
        return reply.stream().filter(RouterOsReplies::isRecord).toList();
    }

    private static String displayName(CustomerUser c) {
        if (c.getFullName() != null && !c.getFullName().isBlank()) return c.getFullName();
        String joined = ((c.getFirstname() == null ? "" : c.getFirstname()) + " "
                + (c.getOtherName() == null ? "" : c.getOtherName())).trim();
        return joined.isBlank() ? c.getUsername() : joined;
    }

    private static Long parseLong(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
