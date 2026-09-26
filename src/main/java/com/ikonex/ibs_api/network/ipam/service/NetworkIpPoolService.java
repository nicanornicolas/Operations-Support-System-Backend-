package com.ikonex.ibs_api.network.ipam.service;

import com.ikonex.ibs_api.network.ipam.dto.IpPoolResponse;
import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;
import com.ikonex.ibs_api.network.ipam.repository.NetworkIpPoolRepository;
import com.ikonex.ibs_api.network.ipam.util.CidrMath;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * IP pool utilization (BACKEND_API_CONCERNS #18). The counting rules are documented
 * on {@link IpPoolResponse}; this class implements them.
 * <p>
 * Deliberately not {@code @Transactional}: router probes are network calls and must
 * not hold a database connection or transaction open. Each read and each counter
 * write is its own short auto-commit statement.
 */
@Slf4j
@Service
public class NetworkIpPoolService {

    public static final String SOURCE_RADIUS = "RADIUS_ACTIVE_SESSIONS";
    public static final String SOURCE_WIREGUARD = "WIREGUARD_PEERS";
    public static final String INVALID_SUBNET = "INVALID_SUBNET";

    private final NetworkIpPoolRepository poolRepository;
    private final NetworkIpPoolLeaseProbe leaseProbe;
    private final ScopedQueryService scopedQueryService;
    private final Duration routerProbeTtl;
    private final Map<Long, PoolProbeResult> routerProbeCache = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemUTC();

    public NetworkIpPoolService(NetworkIpPoolRepository poolRepository,
                                NetworkIpPoolLeaseProbe leaseProbe,
                                ScopedQueryService scopedQueryService,
                                @Value("${ibs.ipam.router-probe-cache-seconds:30}") long routerProbeCacheSeconds) {
        this.poolRepository = poolRepository;
        this.leaseProbe = leaseProbe;
        this.scopedQueryService = scopedQueryService;
        this.routerProbeTtl = Duration.ofSeconds(Math.max(0, routerProbeCacheSeconds));
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    public List<IpPoolResponse> listAllPoolsAsDto() {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        return poolRepository.findAllOrdered(scope).stream()
                .map(this::toDto)
                .toList();
    }

    IpPoolResponse toDto(NetworkIpPoolRow pool) {
        int totalIps;
        try {
            totalIps = CidrMath.assignableCount(pool.subnet(), pool.gateway());
        } catch (IllegalArgumentException ex) {
            log.warn("IP pool {} has an unusable subnet '{}': {}", pool.poolName(), pool.subnet(), ex.getMessage());
            return invalidSubnet(pool, ex.getMessage());
        }

        Probe probe = probe(pool);
        PoolProbeResult result = probe.result();
        int rawUsed;
        boolean stale;
        Instant lastProbedAt;
        if (result.status() == PoolProbeResult.Status.OK) {
            rawUsed = CidrMath.countAssignableInUse(pool.subnet(), pool.gateway(), result.addresses());
            stale = false;
            lastProbedAt = result.sampledAt();
            if (probe.fresh()) {
                persistCounters(pool, totalIps, rawUsed, result.sampledAt());
            }
        } else {
            rawUsed = pool.storedUsedIps() != null ? Math.max(0, pool.storedUsedIps()) : 0;
            stale = true;
            lastProbedAt = pool.lastProbedAt() != null ? pool.lastProbedAt().toInstant() : null;
        }

        int usedIps = Math.min(rawUsed, totalIps);
        return IpPoolResponse.builder()
                .poolId(pool.poolId())
                .poolName(pool.poolName())
                .subnet(pool.subnet())
                .gateway(pool.gateway())
                .serviceType(pool.serviceType())
                .totalIps(totalIps)
                .usedIps(usedIps)
                .rawUsedIps(rawUsed)
                .availableIps(totalIps - usedIps)
                .overCapacity(rawUsed > totalIps)
                .utilizationPercentage(utilization(rawUsed, totalIps))
                .probeStatus(result.status().name())
                .stale(stale)
                .probeError(result.error())
                .lastProbedAt(lastProbedAt)
                .usageSource(result.source())
                .build();
    }

    /** Percentage of capacity in use, one decimal, clamped to 0..100. */
    static double utilization(int rawUsed, int totalIps) {
        if (totalIps <= 0) {
            return rawUsed > 0 ? 100.0 : 0.0;
        }
        double pct = Math.min(100.0, Math.max(0.0, (rawUsed * 100.0) / totalIps));
        return Math.round(pct * 10.0) / 10.0;
    }

    private Probe probe(NetworkIpPoolRow pool) {
        Instant now = clock.instant();
        String type = pool.serviceType() == null ? "" : pool.serviceType().toUpperCase();
        switch (type) {
            case "PPPOE_WAN":
                return new Probe(dbProbe(SOURCE_RADIUS, now, () -> poolRepository.findActiveRadiusFramedIps(pool.subnet())), true);
            case "WIREGUARD":
                return new Probe(dbProbe(SOURCE_WIREGUARD, now, () -> poolRepository.findEnabledWireGuardPeerIps().stream()
                        .map(NetworkIpPoolService::stripPrefix).toList()), true);
            default:
                PoolProbeResult cached = routerProbeCache.get(pool.poolId());
                if (cached != null && cached.status() == PoolProbeResult.Status.OK
                        && Duration.between(cached.sampledAt(), now).compareTo(routerProbeTtl) < 0) {
                    return new Probe(cached, false);
                }
                PoolProbeResult live = leaseProbe.probeLeases(pool);
                if (live.status() == PoolProbeResult.Status.OK) {
                    live = new PoolProbeResult(live.status(), live.addresses(), live.source(), null, now);
                    routerProbeCache.put(pool.poolId(), live);
                } else {
                    routerProbeCache.remove(pool.poolId());
                }
                return new Probe(live, true);
        }
    }

    private static PoolProbeResult dbProbe(String source, Instant now, java.util.function.Supplier<List<String>> query) {
        try {
            return PoolProbeResult.ok(source, query.get(), now);
        } catch (DataAccessException ex) {
            log.warn("IP pool usage query failed ({}): {}", source, ex.getMostSpecificCause().getMessage());
            return PoolProbeResult.failed(source, "Usage query failed", now);
        }
    }

    private void persistCounters(NetworkIpPoolRow pool, int totalIps, int rawUsed, Instant sampledAt) {
        try {
            poolRepository.updateProbeCounters(pool.poolId(), totalIps, rawUsed, sampledAt);
        } catch (DataAccessException ex) {
            // The response is still correct (it is the live value); only the fallback cache is behind.
            log.warn("Could not store probe counters for pool {}: {}", pool.poolName(), ex.getMostSpecificCause().getMessage());
        }
    }

    private IpPoolResponse invalidSubnet(NetworkIpPoolRow pool, String error) {
        return IpPoolResponse.builder()
                .poolId(pool.poolId())
                .poolName(pool.poolName())
                .subnet(pool.subnet())
                .gateway(pool.gateway())
                .serviceType(pool.serviceType())
                .totalIps(0)
                .usedIps(0)
                .rawUsedIps(0)
                .availableIps(0)
                .overCapacity(false)
                .utilizationPercentage(0.0)
                .probeStatus(INVALID_SUBNET)
                .stale(true)
                .probeError("Invalid IPv4 subnet: " + error)
                .lastProbedAt(pool.lastProbedAt() != null ? pool.lastProbedAt().toInstant() : null)
                .build();
    }

    private static String stripPrefix(String value) {
        if (value == null) {
            return null;
        }
        int slash = value.indexOf('/');
        return slash < 0 ? value.trim() : value.substring(0, slash).trim();
    }

    private record Probe(PoolProbeResult result, boolean fresh) {
    }
}
