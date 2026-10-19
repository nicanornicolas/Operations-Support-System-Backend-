package com.ikonex.ibs_api.provisioning.service;

import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.provisioning.dto.NasRouterKpis;
import com.ikonex.ibs_api.provisioning.dto.NasRouterListResponse;
import com.ikonex.ibs_api.provisioning.dto.NasRouterRow;
import com.ikonex.ibs_api.provisioning.repository.NasRouterRawRow;
import com.ikonex.ibs_api.provisioning.repository.NasRouterRepository;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class NasRouterService {

    public static final String ONLINE = "ONLINE";
    public static final String DEGRADED = "DEGRADED";
    public static final String OFFLINE = "OFFLINE";
    public static final String NOT_PROVISIONED = "NOT_PROVISIONED";
    /** Telemetry polls every 30 s (monitoring.telemetry.interval-ms); 5 min = 10 missed polls. */
    public static final Duration TELEMETRY_STALE_AFTER = Duration.ofMinutes(5);

    private final NasRouterRepository repository;
    private final ScopedQueryService scopedQueryService;
    private final LiveSessionRepository liveSessionRepository;
    private Clock clock = Clock.systemUTC();

    void setClock(Clock clock) {
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public NasRouterListResponse listNasRouters() {
        // Tenant boundary: non-SYSADMIN callers only see their company's routers.
        return listNasRoutersForScope(scopedQueryService.resolveEffectiveCompanyScope(null));
    }

    /** For callers that already resolved the tenant scope (null = all companies). */
    @Transactional(readOnly = true)
    public NasRouterListResponse listNasRoutersForScope(String scope) {
        Instant now = clock.instant();
        Map<Long, LiveSessionRepository.RouterOnline> online = liveSessionRepository.onlineByRouter(scope);
        List<NasRouterRow> rows = repository.findNasRouters().stream()
                .filter(raw -> scope == null || scope.equals(raw.companyCode()))
                .map(raw -> toRow(raw, now, online))
                .toList();
        return NasRouterListResponse.builder()
                .kpis(kpis(rows))
                .rows(rows)
                .build();
    }

    /** Without live counts: sessions fall back to the open RADIUS rows on the router's NAS address. */
    NasRouterRow toRow(NasRouterRawRow raw, Instant now) {
        return toRow(raw, now, null);
    }

    /**
     * @param online live sessions per router as the live sessions page counts them, or null when
     *               not available. A router missing from a non-null map has none online.
     */
    NasRouterRow toRow(NasRouterRawRow raw, Instant now, Map<Long, LiveSessionRepository.RouterOnline> online) {
        boolean hasTelemetry = raw.snapshotAt() != null;
        Instant snapshotAt = ApiTime.fromEat(raw.snapshotAt());
        return NasRouterRow.builder()
                .routerId(raw.routerId())
                .deviceId(raw.deviceId())
                .name(raw.name())
                .model(raw.model())
                .serialNumber(raw.serialNumber())
                .status(status(raw, now))
                .online(online(raw))
                .managementIp(raw.managementIp())
                .winboxTunnelAddress(raw.winboxTunnelAddress())
                .winboxTunnelPort(raw.winboxTunnelPort())
                .activeSessions(activeSessions(raw, now, liveCount(online, raw.deviceId())))
                .cpuUsage(hasTelemetry ? raw.cpuUsage() : null)
                .latencyMs(hasTelemetry ? raw.latencyMs() : null)
                .freeMemory(hasTelemetry ? raw.freeMemory() : null)
                .totalMemory(hasTelemetry ? raw.totalMemory() : null)
                .uptime(raw.uptime())
                .snapshotAt(snapshotAt)
                .telemetryStatus(telemetryStatus(snapshotAt, now))
                .companyCode(raw.companyCode())
                .stationName(raw.stationName())
                .links(links(raw.routerId(), raw.deviceId()))
                .build();
    }

    static String telemetryStatus(Instant snapshotAt, Instant now) {
        if (snapshotAt == null) {
            return "UNAVAILABLE";
        }
        return Duration.between(snapshotAt, now).compareTo(TELEMETRY_STALE_AFTER) > 0 ? "STALE" : "LIVE";
    }

    static NasRouterRow.Links links(Long routerId, Long deviceId) {
        return NasRouterRow.Links.builder()
                .router(routerId == null ? null : "/api/v1/network-routers/" + routerId)
                .routerAction(routerId == null ? null : "/api/v1/network-routers/" + routerId + "/action")
                .telemetryLatest(routerId == null ? null : "/api/v1/network/monitoring/router/" + routerId + "/latest")
                .deviceInterfaces(deviceId == null ? null : "/api/v1/network-devices/" + deviceId + "/interfaces")
                .deviceStatus(deviceId == null ? null : "/api/v1/network-devices/" + deviceId + "/status")
                .deviceDelete(deviceId == null ? null : "/api/v1/network-devices/" + deviceId)
                .build();
    }

    static NasRouterKpis kpis(List<NasRouterRow> rows) {
        long healthy = count(rows, ONLINE);
        long degraded = count(rows, DEGRADED);
        long offline = count(rows, OFFLINE);
        long notProvisioned = count(rows, NOT_PROVISIONED);
        List<NasRouterRow> withTelemetry = rows.stream()
                .filter(row -> "LIVE".equals(row.getTelemetryStatus()))
                .toList();
        BigDecimal cpuAvg = withTelemetry.isEmpty() ? null
                : BigDecimal.valueOf(withTelemetry.stream().mapToLong(row -> safeInt(row.getCpuUsage())).sum())
                .divide(BigDecimal.valueOf(withTelemetry.size()), 2, RoundingMode.HALF_UP);
        List<Double> memory = withTelemetry.stream()
                .map(row -> memoryUsedPercent(row.getFreeMemory(), row.getTotalMemory()))
                .filter(Objects::nonNull)
                .toList();
        BigDecimal memoryAvg = memory.isEmpty() ? null
                : BigDecimal.valueOf(memory.stream().mapToDouble(Double::doubleValue).sum())
                .divide(BigDecimal.valueOf(memory.size()), 2, RoundingMode.HALF_UP);

        return NasRouterKpis.builder()
                .totalCount((long) rows.size())
                .onlineCount(healthy + degraded)
                .offlineCount(offline)
                .healthyCount(healthy)
                .degradedCount(degraded)
                .notProvisionedCount(notProvisioned)
                .cpuAvg(cpuAvg)
                .memoryAvg(memoryAvg)
                .rowsWithTelemetry((long) withTelemetry.size())
                .activeSessionsTotal(rows.stream().mapToLong(row -> safeInt(row.getActiveSessions())).sum())
                .build();
    }

    private static long count(List<NasRouterRow> rows, String status) {
        return rows.stream().filter(row -> status.equals(row.getStatus())).count();
    }

    static String status(NasRouterRawRow raw, Instant now) {
        if (raw.routerId() == null) {
            return NOT_PROVISIONED;
        }
        if (!online(raw)) {
            return OFFLINE;
        }
        // Resource thresholds only apply to LIVE telemetry; missing or stale telemetry
        // is not current evidence of health or of degradation.
        if ("LIVE".equals(telemetryStatus(ApiTime.fromEat(raw.snapshotAt()), now))) {
            Double memoryUsed = memoryUsedPercent(raw.freeMemory(), raw.totalMemory());
            if (safeInt(raw.cpuUsage()) >= 85 || (memoryUsed != null && memoryUsed >= 90)) {
                return DEGRADED;
            }
        }
        String nodeStatus = raw.routerNodeStatus() == null ? "" : raw.routerNodeStatus().toUpperCase(Locale.ROOT);
        if (nodeStatus.contains("DEGRADED") || nodeStatus.contains("WARNING")) {
            return DEGRADED;
        }
        return ONLINE;
    }

    static boolean online(NasRouterRawRow raw) {
        if (Boolean.TRUE.equals(raw.deviceOnline())) {
            return true;
        }
        String nodeStatus = raw.routerNodeStatus() == null ? "" : raw.routerNodeStatus().toUpperCase(Locale.ROOT);
        return nodeStatus.equals("ONLINE") || nodeStatus.equals("UP") || nodeStatus.equals("ACTIVE");
    }

    /**
     * Sessions online on this router, as the dashboard and the live sessions page count
     * them: the larger of the router's own LIVE count and the live sessions attributed to
     * it. The router's count alone is not trusted: a router whose count cannot be read
     * stores 0. Without either, the open RADIUS sessions on its NAS address.
     */
    static int activeSessions(NasRouterRawRow raw, Instant now, LiveSessionRepository.RouterOnline online) {
        boolean live = "LIVE".equals(telemetryStatus(ApiTime.fromEat(raw.snapshotAt()), now));
        int reported = live ? safeInt(raw.snapshotPppoeSessions()) + safeInt(raw.snapshotHotspotSessions()) : 0;
        int counted = online == null ? safeInt(raw.fallbackActiveSessions()) : (int) online.total();
        return Math.max(reported, counted);
    }

    private static final LiveSessionRepository.RouterOnline NONE_ONLINE = new LiveSessionRepository.RouterOnline(0, 0, 0);

    /**
     * The router's live count, zero when the map was read and the router is not in it. Treating
     * "not in the map" as "no count" made a router that went silent show every open RADIUS row it
     * left behind: on 18 Oct the two Tukutane routers, silent since 21:09 the night before, showed
     * 96 and 129 "sessions" next to an Offline badge.
     */
    static LiveSessionRepository.RouterOnline liveCount(Map<Long, LiveSessionRepository.RouterOnline> online,
                                                        Long deviceId) {
        if (online == null) {
            return null;
        }
        // no device row: it cannot be in the map (keyed by device), so keep the NAS-address count
        return deviceId == null ? null : online.getOrDefault(deviceId, NONE_ONLINE);
    }

    static int activeSessions(NasRouterRawRow raw, Instant now) {
        return activeSessions(raw, now, null);
    }

    private static Double memoryUsedPercent(Long freeMemory, Long totalMemory) {
        if (totalMemory == null || totalMemory <= 0) {
            return null;
        }
        long safeFree = Math.max(0L, freeMemory == null ? 0L : freeMemory);
        long used = Math.max(0L, totalMemory - safeFree);
        return (used * 100.0) / totalMemory;
    }

    private static int safeInt(Integer value) {
        return value == null ? 0 : value;
    }
}
