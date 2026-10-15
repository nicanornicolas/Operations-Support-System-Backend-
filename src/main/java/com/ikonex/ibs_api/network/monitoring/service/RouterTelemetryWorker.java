package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.network.monitoring.entity.RouterHealthSnapshot;
import com.ikonex.ibs_api.network.monitoring.repository.RouterHealthSnapshotRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class RouterTelemetryWorker {

    private final NetworkRouterRepository networkRouterRepository;
    private final RouterHealthSnapshotRepository snapshotRepository;
    private final MikrotikClientManager mikrotikClientManager;
    private final RouterTelemetryBroker telemetryBroker;
    private final TenantRunner tenantRunner;
    private final java.util.Set<String> reportedRefusals = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final RouterOutageTracker outageTracker;

    @Async("taskExecutor")
    public void collectTelemetryForRouter(NetworkRouter router) {
        String ip = router.getVpnIp() != null ? router.getVpnIp() : router.getIpAddress();
        int port = router.getApiPort() != null ? router.getApiPort() : 8728;
        Probe probe = probe(ip);

        try (MikrotikConnection conn = mikrotikClientManager.openConnection(
                ip, port, router.getRouterUsername(), router.getRouterPassword())) {

            List<Map<String, String>> resourceResult = conn.executeCommand("/system/resource/print");
            if (resourceResult.isEmpty()) {
                log.warn("No resource data from router {}", router.getName());
                outageTracker.observe(router, RouterOutageTracker.Observation.RESPONDING, null);
                return;
            }
            Map<String, String> resources = resourceResult.get(0);

            List<Map<String, String>> uptimeResult = conn.executeCommand("/system/uptime/print");
            String uptime = uptimeResult.isEmpty() ? "0s" : uptimeResult.get(0).getOrDefault("uptime", "0s");
            if ("0s".equals(uptime)) {
                uptime = resources.getOrDefault("uptime", "0s");
            }

            // Rows are counted here: "=count-only=" came back without a count from every
            // router (all stored snapshots held 0 sessions while RADIUS had them online).
            // 0 is also stored when the router refuses the command; the router list then
            // shows the open RADIUS sessions instead.
            int pppoeActive = activeEntries(conn, router, "/ppp/active/print");
            int hotspotActive = activeEntries(conn, router, "/ip/hotspot/active/print");

            BigDecimal temperature = null;
            try {
                temperature = RouterOsReplies.temperature(conn.executeCommand("/system/health/print"));
            } catch (Exception e) {
                log.debug("Could not read board health from {}: {}", router.getName(), e.getMessage());
            }

            RouterHealthSnapshot snapshot = RouterHealthSnapshot.builder()
                    .routerId(router.getIdxno())
                    .cpuUsage(parseIntOrDefault(resources.get("cpu-load"), 0))
                    .totalMemory(parseLongOrDefault(resources.get("total-memory"), 0L))
                    .freeMemory(parseLongOrDefault(resources.get("free-memory"), 0L))
                    .temperature(temperature)
                    .activePppoeSessions(pppoeActive)
                    .activeHotspotSessions(hotspotActive)
                    .uptime(uptime)
                    .latencyMs(probe.latencyMs() != null ? probe.latencyMs() : 0)
                    .packetLossPct(probe.lossPct())
                    .totalDisk(parseLongOrNull(resources.get("total-hdd-space")))
                    .freeDisk(parseLongOrNull(resources.get("free-hdd-space")))
                    .routerOsVersion(truncate(resources.get("version"), 60))
                    .build();
            applyWanRate(conn, router, snapshot);

            snapshotRepository.save(snapshot);
            telemetryBroker.publish(router.getIdxno(), snapshot);
            outageTracker.observe(router, RouterOutageTracker.Observation.UP, uptime);
            log.debug("Telemetry collected for router {}: CPU={}%, Mem={}%, PPPoE={}, Hotspot={}",
                    router.getName(), snapshot.getCpuUsage(),
                    snapshot.getTotalMemory() > 0
                            ? (100 - (snapshot.getFreeMemory() * 100 / snapshot.getTotalMemory()))
                            : 0,
                    pppoeActive, hotspotActive);

        } catch (Exception e) {
            log.warn("Telemetry collection failed for router {} ({}): {}", router.getName(), ip, e.getMessage());
            // Down = no API answer AND no probe reply. A router that still answers probes
            // (wrong password, API busy) is not an outage, so nothing is recorded for it.
            if (probe.lossPct() >= 100) {
                recordUnreachable(router);
                outageTracker.observe(router, RouterOutageTracker.Observation.DOWN, null);
            } else {
                outageTracker.observe(router, RouterOutageTracker.Observation.RESPONDING, null);
            }
        }
    }

    private int activeEntries(MikrotikConnection conn, NetworkRouter router, String printCommand) {
        try {
            List<Map<String, String>> reply = conn.executeCommand(printCommand, "=.proplist=.id");
            Integer count = RouterOsReplies.rowCount(reply);
            if (count == null) {
                reportRefusal(router, printCommand, RouterOsReplies.refusalReason(reply));
                return 0;
            }
            return count;
        } catch (Exception e) {
            log.warn("Could not read {} from {}: {}", printCommand, router.getName(), e.getMessage());
            return 0;
        }
    }

    /**
     * A refusal repeats on every cycle (30 s) for as long as its cause lasts, so it is
     * logged once per router, command and reason, with the router's own words.
     */
    private void reportRefusal(NetworkRouter router, String printCommand, String reason) {
        String key = router.getIdxno() + "|" + printCommand + "|" + reason;
        if (reportedRefusals.add(key)) {
            log.warn("Router {} refused {}: {}; active count not read (logged once per reason)",
                    router.getName(), printCommand, reason);
        }
    }

    /** An outage row: uptime and incidents are read from these. */
    private void recordUnreachable(NetworkRouter router) {
        try {
            RouterHealthSnapshot down = RouterHealthSnapshot.builder()
                    .routerId(router.getIdxno())
                    .reachable(false)
                    .cpuUsage(0)
                    .totalMemory(0L)
                    .freeMemory(0L)
                    .uptime("")
                    .latencyMs(0)
                    .packetLossPct(100)
                    .build();
            snapshotRepository.save(down);
            telemetryBroker.publish(router.getIdxno(), down);
        } catch (Exception e) {
            log.warn("Could not record outage snapshot for router {}: {}", router.getName(), e.getMessage());
        }
    }

    record Probe(Integer latencyMs, int lossPct) {
    }

    /**
     * Three reachability probes from this server over the management tunnel: ICMP echo when
     * the process may open raw sockets, otherwise a TCP connect to port 7, where the router's
     * refusal is as good an answer. Latency is the mean of the replies.
     */
    Probe probe(String ip) {
        int replies = 0;
        long totalNanos = 0;
        for (int i = 0; i < PROBE_COUNT; i++) {
            try {
                long start = System.nanoTime();
                if (java.net.InetAddress.getByName(ip).isReachable(PROBE_TIMEOUT_MS)) {
                    totalNanos += System.nanoTime() - start;
                    replies++;
                }
            } catch (Exception ignored) {
                // counted as lost
            }
        }
        Integer latency = replies == 0 ? null : (int) Math.max(1, Math.round(totalNanos / (double) replies / 1_000_000d));
        return new Probe(latency, (PROBE_COUNT - replies) * 100 / PROBE_COUNT);
    }

    /** Sums the current bit rate of the interfaces in the ZTP "ibs-wan" list; left empty on routers without it. */
    private void applyWanRate(MikrotikConnection conn, NetworkRouter router, RouterHealthSnapshot snapshot) {
        try {
            List<String> wan = conn.executeCommand("/interface/list/member/print", "?list=ibs-wan").stream()
                    .filter(RouterOsReplies::isRecord)
                    .map(row -> row.get("interface"))
                    .filter(name -> name != null && !name.isBlank())
                    .toList();
            if (wan.isEmpty()) {
                return;
            }
            long rx = 0;
            long tx = 0;
            for (Map<String, String> row : conn.executeCommand("/interface/monitor-traffic",
                    "=interface=" + String.join(",", wan), "=once=")) {
                if (!RouterOsReplies.isRecord(row)) continue;
                rx += parseLongOrDefault(row.get("rx-bits-per-second"), 0L);
                tx += parseLongOrDefault(row.get("tx-bits-per-second"), 0L);
            }
            snapshot.setWanRxBps(rx);
            snapshot.setWanTxBps(tx);
        } catch (Exception e) {
            log.debug("Could not read WAN rate from {}: {}", router.getName(), e.getMessage());
        }
    }

    private static final int PROBE_COUNT = 3;
    private static final int PROBE_TIMEOUT_MS = 1000;

    private Long parseLongOrNull(String value) {
        try {
            return value != null ? Long.valueOf(value.trim()) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String truncate(String value, int max) {
        return value == null ? null : (value.length() > max ? value.substring(0, max) : value);
    }

    public void collectTelemetryForAllRouters() {
        List<NetworkRouter> routers = networkRouterRepository.findAll().stream()
                .filter(r -> r.getRouterPassword() != null && !r.getRouterPassword().isBlank())
                .filter(r -> "AUTHENTICATED".equalsIgnoreCase(r.getAuthenticationStatus()))
                // a retired router keeps its record for the history but is no longer watched:
                // probing it only produces an outage that can never end
                .filter(r -> !"RETIRED".equalsIgnoreCase(r.getNodeStatus()))
                .toList();

        tenantRunner.forEachByCompany("job:router-telemetry", routers, NetworkRouter::getCompanyId,
                this::collectTelemetryForRouter);
        log.info("Telemetry collection dispatched for {} authenticated routers with valid credentials", routers.size());
    }

    public List<RouterHealthSnapshot> getLatestSnapshots() {
        List<NetworkRouter> routers = networkRouterRepository.findAll().stream()
                .filter(r -> r.getRouterPassword() != null && !r.getRouterPassword().isBlank())
                .filter(r -> "AUTHENTICATED".equalsIgnoreCase(r.getAuthenticationStatus()))
                // a retired router keeps its record for the history but is no longer watched:
                // probing it only produces an outage that can never end
                .filter(r -> !"RETIRED".equalsIgnoreCase(r.getNodeStatus()))
                .toList();

        return routers.stream()
                .map(r -> snapshotRepository.findLatestByRouterId(r.getIdxno()))
                .filter(s -> s != null)
                .toList();
    }

    private int parseIntOrDefault(String value, int defaultValue) {
        try {
            return value != null ? Integer.parseInt(value.trim()) : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private long parseLongOrDefault(String value, long defaultValue) {
        try {
            return value != null ? Long.parseLong(value.trim()) : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}