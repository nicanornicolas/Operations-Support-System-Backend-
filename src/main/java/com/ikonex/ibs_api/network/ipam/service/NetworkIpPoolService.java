package com.ikonex.ibs_api.network.ipam.service;

import com.ikonex.ibs_api.network.ipam.dto.IpPoolResponse;
import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;
import com.ikonex.ibs_api.network.ipam.repository.NetworkIpPoolRepository;
import com.ikonex.ibs_api.network.ipam.util.CidrMath;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
public class NetworkIpPoolService {

    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final NetworkIpPoolRepository poolRepository;
    private final NetworkIpPoolLeaseProbe leaseProbe;

    @Transactional
    public List<IpPoolResponse> listAllPoolsAsDto() {
        OffsetDateTime probedAt = OffsetDateTime.now(EAT_ZONE);
        return poolRepository.findAllOrdered().stream()
                .map(pool -> toDto(pool, probedAt))
                .toList();
    }

    private IpPoolResponse toDto(NetworkIpPoolRow pool, OffsetDateTime probedAt) {
        int totalIps = CidrMath.usableHostCountMinusNetworkGatewayBroadcast(pool.subnet());
        int liveUsedIps = "WIREGUARD".equalsIgnoreCase(pool.serviceType())
                ? poolRepository.countEnabledWireGuardPeers()
                : leaseProbe.countLeases(pool);
        int usedIps = Math.max(valueOrZero(pool.storedUsedIps()), liveUsedIps);
        int availableIps = Math.max(0, totalIps - usedIps);
        double utilization = totalIps == 0 ? 0.0 : (usedIps * 100.0) / totalIps;

        poolRepository.updateProbeCounters(pool.poolId(), totalIps, usedIps, probedAt);

        return IpPoolResponse.builder()
                .poolName(pool.poolName())
                .subnet(pool.subnet())
                .gateway(pool.gateway())
                .totalIps(totalIps)
                .usedIps(usedIps)
                .availableIps(availableIps)
                .utilizationPercentage(roundOneDecimal(utilization))
                .serviceType(pool.serviceType())
                .build();
    }

    private static int valueOrZero(Integer value) {
        return value != null ? value : 0;
    }

    private static double roundOneDecimal(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}
