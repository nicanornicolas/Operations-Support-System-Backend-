package com.ikonex.ibs_api.network.ipam.entity;

import java.time.OffsetDateTime;

public record NetworkIpPoolRow(
        Long poolId,
        String poolName,
        String subnet,
        String gateway,
        String serviceType,
        Long networkDeviceId,
        String deviceName,
        String deviceIpAddress,
        Integer devicePort,
        String deviceUsername,
        String devicePassword,
        Integer storedTotalIps,
        Integer storedUsedIps,
        OffsetDateTime lastProbedAt,
        String companyId
) {
}
