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

    @Async("taskExecutor")
    public void collectTelemetryForRouter(NetworkRouter router) {
        String ip = router.getVpnIp() != null ? router.getVpnIp() : router.getIpAddress();
        int port = router.getApiPort() != null ? router.getApiPort() : 8728;

        try (MikrotikConnection conn = mikrotikClientManager.openConnection(
                ip, port, router.getRouterUsername(), router.getRouterPassword())) {

            List<Map<String, String>> resourceResult = conn.executeCommand("/system/resource/print");
            if (resourceResult.isEmpty()) {
                log.warn("No resource data from router {}", router.getName());
                return;
            }
            Map<String, String> resources = resourceResult.get(0);

            List<Map<String, String>> uptimeResult = conn.executeCommand("/system/uptime/print");
            String uptime = uptimeResult.isEmpty() ? "0s" : uptimeResult.get(0).getOrDefault("uptime", "0s");
            if ("0s".equals(uptime)) {
                uptime = resources.getOrDefault("uptime", "0s");
            }

            int pppoeActive = 0;
            try {
                pppoeActive = RouterOsReplies.countOnly(conn.executeCommand("/ppp/active/print", "=count-only="));
            } catch (Exception e) {
                log.debug("Could not get PPPoE active count from {}: {}", router.getName(), e.getMessage());
            }

            int hotspotActive = 0;
            try {
                hotspotActive = RouterOsReplies.countOnly(conn.executeCommand("/ip/hotspot/active/print", "=count-only="));
            } catch (Exception e) {
                log.debug("Could not get Hotspot active count from {}: {}", router.getName(), e.getMessage());
            }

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
                    .latencyMs(0)
                    .build();

            snapshotRepository.save(snapshot);
            telemetryBroker.publish(router.getIdxno(), snapshot);
            log.debug("Telemetry collected for router {}: CPU={}%, Mem={}%, PPPoE={}, Hotspot={}",
                    router.getName(), snapshot.getCpuUsage(),
                    snapshot.getTotalMemory() > 0
                            ? (100 - (snapshot.getFreeMemory() * 100 / snapshot.getTotalMemory()))
                            : 0,
                    pppoeActive, hotspotActive);

        } catch (Exception e) {
            log.warn("Telemetry collection failed for router {} ({}): {}", router.getName(), ip, e.getMessage());
        }
    }

    public void collectTelemetryForAllRouters() {
        List<NetworkRouter> routers = networkRouterRepository.findAll().stream()
                .filter(r -> r.getRouterPassword() != null && !r.getRouterPassword().isBlank())
                .filter(r -> "AUTHENTICATED".equalsIgnoreCase(r.getAuthenticationStatus()))
                .toList();

        tenantRunner.forEachByCompany("job:router-telemetry", routers, NetworkRouter::getCompanyId,
                this::collectTelemetryForRouter);
        log.info("Telemetry collection dispatched for {} authenticated routers with valid credentials", routers.size());
    }

    public List<RouterHealthSnapshot> getLatestSnapshots() {
        List<NetworkRouter> routers = networkRouterRepository.findAll().stream()
                .filter(r -> r.getRouterPassword() != null && !r.getRouterPassword().isBlank())
                .filter(r -> "AUTHENTICATED".equalsIgnoreCase(r.getAuthenticationStatus()))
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