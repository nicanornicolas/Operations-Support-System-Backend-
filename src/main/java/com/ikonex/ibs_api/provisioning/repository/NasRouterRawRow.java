package com.ikonex.ibs_api.provisioning.repository;

import java.time.LocalDateTime;

public record NasRouterRawRow(
        Long routerId,
        Long deviceId,
        String name,
        String model,
        String serialNumber,
        Boolean deviceOnline,
        String routerNodeStatus,
        String managementIp,
        String winboxTunnelAddress,
        Integer winboxTunnelPort,
        Integer snapshotPppoeSessions,
        Integer snapshotHotspotSessions,
        Integer fallbackActiveSessions,
        Integer cpuUsage,
        Integer latencyMs,
        Long freeMemory,
        Long totalMemory,
        String uptime,
        LocalDateTime snapshotAt,
        String companyCode,
        String stationName
) {
}
