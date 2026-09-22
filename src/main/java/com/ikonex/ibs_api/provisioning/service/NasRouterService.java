package com.ikonex.ibs_api.provisioning.service;

import com.ikonex.ibs_api.provisioning.dto.NasRouterKpis;
import com.ikonex.ibs_api.provisioning.dto.NasRouterListResponse;
import com.ikonex.ibs_api.provisioning.dto.NasRouterRow;
import com.ikonex.ibs_api.provisioning.repository.NasRouterRawRow;
import com.ikonex.ibs_api.provisioning.repository.NasRouterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class NasRouterService {

    private final NasRouterRepository repository;

    @Transactional(readOnly = true)
    public NasRouterListResponse listNasRouters() {
        List<NasRouterRow> rows = repository.findNasRouters().stream()
                .map(this::toRow)
                .toList();
        return NasRouterListResponse.builder()
                .kpis(kpis(rows))
                .rows(rows)
                .build();
    }

    private NasRouterRow toRow(NasRouterRawRow raw) {
        int activeSessions = activeSessions(raw);
        return NasRouterRow.builder()
                .routerId(raw.routerId())
                .deviceId(raw.deviceId())
                .name(raw.name())
                .model(raw.model())
                .serialNumber(raw.serialNumber())
                .status(status(raw, activeSessions))
                .online(online(raw))
                .managementIp(raw.managementIp())
                .winboxTunnelAddress(raw.winboxTunnelAddress())
                .winboxTunnelPort(raw.winboxTunnelPort())
                .activeSessions(activeSessions)
                .cpuUsage(safeInt(raw.cpuUsage()))
                .freeMemory(safeLong(raw.freeMemory()))
                .totalMemory(safeLong(raw.totalMemory()))
                .uptime(raw.uptime())
                .snapshotAt(raw.snapshotAt())
                .companyCode(raw.companyCode())
                .stationName(raw.stationName())
                .build();
    }

    private NasRouterKpis kpis(List<NasRouterRow> rows) {
        long onlineCount = rows.stream().filter(row -> Boolean.TRUE.equals(row.getOnline())).count();
        long healthyCount = rows.stream().filter(row -> "ONLINE".equals(row.getStatus())).count();
        long activeSessionsTotal = rows.stream().mapToLong(row -> safeInt(row.getActiveSessions())).sum();
        BigDecimal cpuAvg = rows.isEmpty() ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.valueOf(rows.stream().mapToLong(row -> safeInt(row.getCpuUsage())).sum())
                .divide(BigDecimal.valueOf(rows.size()), 2, RoundingMode.HALF_UP);
        BigDecimal memoryAvg = rows.isEmpty() ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.valueOf(rows.stream().mapToDouble(this::memoryUsedPercent).sum())
                .divide(BigDecimal.valueOf(rows.size()), 2, RoundingMode.HALF_UP);

        return NasRouterKpis.builder()
                .totalCount((long) rows.size())
                .onlineCount(onlineCount)
                .offlineCount(rows.size() - onlineCount)
                .healthyCount(healthyCount)
                .cpuAvg(cpuAvg)
                .memoryAvg(memoryAvg)
                .activeSessionsTotal(activeSessionsTotal)
                .build();
    }

    private String status(NasRouterRawRow raw, int activeSessions) {
        if (raw.routerId() == null) {
            return "NOT_PROVISIONED";
        }
        boolean online = online(raw);
        if (!online) {
            return "OFFLINE";
        }
        if (safeInt(raw.cpuUsage()) >= 85 || memoryUsedPercent(safeLong(raw.freeMemory()), safeLong(raw.totalMemory())) >= 90) {
            return "DEGRADED";
        }
        String nodeStatus = raw.routerNodeStatus() == null ? "" : raw.routerNodeStatus().toUpperCase(Locale.ROOT);
        if (nodeStatus.contains("DEGRADED") || nodeStatus.contains("WARNING")) {
            return "DEGRADED";
        }
        return "ONLINE";
    }

    private boolean online(NasRouterRawRow raw) {
        if (Boolean.TRUE.equals(raw.deviceOnline())) {
            return true;
        }
        String nodeStatus = raw.routerNodeStatus() == null ? "" : raw.routerNodeStatus().toUpperCase(Locale.ROOT);
        return nodeStatus.equals("ONLINE") || nodeStatus.equals("UP") || nodeStatus.equals("ACTIVE");
    }

    private int activeSessions(NasRouterRawRow raw) {
        if (raw.snapshotPppoeSessions() != null || raw.snapshotHotspotSessions() != null) {
            return safeInt(raw.snapshotPppoeSessions()) + safeInt(raw.snapshotHotspotSessions());
        }
        return safeInt(raw.fallbackActiveSessions());
    }

    private double memoryUsedPercent(NasRouterRow row) {
        return memoryUsedPercent(row.getFreeMemory(), row.getTotalMemory());
    }

    private double memoryUsedPercent(Long freeMemory, Long totalMemory) {
        if (totalMemory == null || totalMemory <= 0) {
            return 0.0;
        }
        long safeFree = Math.max(0L, freeMemory == null ? 0L : freeMemory);
        long used = Math.max(0L, totalMemory - safeFree);
        return (used * 100.0) / totalMemory;
    }

    private int safeInt(Integer value) {
        return value == null ? 0 : value;
    }

    private long safeLong(Long value) {
        return value == null ? 0L : value;
    }
}
