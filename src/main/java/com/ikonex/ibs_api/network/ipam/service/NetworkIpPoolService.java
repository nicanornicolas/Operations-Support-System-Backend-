package com.ikonex.ibs_api.network.ipam.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * IP pool utilization (BACKEND_API_CONCERNS #18). The counting rules are documented
 * on {@link IpPoolResponse}; this class implements them.
 * <p>
 * Deliberately not {@code @Transactional}: router probes are network calls and must
 * not hold a database connection or transaction open. Each read and each counter
 * write is its own short auto-commit statement.
 * <p>
 * Router probes are made once per DEVICE, not per pool, and cached per device:
 * a successful sample for {@code ibs.ipam.router-probe-cache-seconds} (30 s), a
 * failure for {@code ibs.ipam.router-failure-cache-seconds} (15 s). Each probe is
 * bounded by the probe's own connect/read timeout, so a request with N distinct
 * unreachable routers costs at most N x timeout once, then nothing for 15 s.
 */
@Slf4j
@Service
public class NetworkIpPoolService {

    public static final String SOURCE_RADIUS = "RADIUS_ACTIVE_SESSIONS";
    public static final String SOURCE_WIREGUARD = "WIREGUARD_PEERS";
    public static final String INVALID_SUBNET = PoolProbeResult.INVALID_SUBNET;

    /** Unchanged counters are re-written at most this often (keeps lastProbedAt meaningful). */
    static final Duration UNCHANGED_REWRITE_INTERVAL = Duration.ofMinutes(5);

    private final NetworkIpPoolRepository poolRepository;
    private final NetworkIpPoolLeaseProbe leaseProbe;
    private final ScopedQueryService scopedQueryService;
    private final Duration routerOkTtl;
    private final Duration routerFailureTtl;
    private final Duration radiusSessionMaxAge;
    private final Map<Long, PoolProbeResult> deviceProbeCache = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemUTC();

    public NetworkIpPoolService(NetworkIpPoolRepository poolRepository,
                                NetworkIpPoolLeaseProbe leaseProbe,
                                ScopedQueryService scopedQueryService,
                                @Value("${ibs.ipam.router-probe-cache-seconds:30}") long routerOkCacheSeconds,
                                @Value("${ibs.ipam.router-failure-cache-seconds:15}") long routerFailureCacheSeconds,
                                @Value("${ibs.ipam.radius-session-max-age-minutes:60}") long radiusSessionMaxAgeMinutes) {
        this.poolRepository = poolRepository;
        this.leaseProbe = leaseProbe;
        this.scopedQueryService = scopedQueryService;
        this.routerOkTtl = Duration.ofSeconds(Math.max(0, routerOkCacheSeconds));
        this.routerFailureTtl = Duration.ofSeconds(Math.max(0, routerFailureCacheSeconds));
        this.radiusSessionMaxAge = Duration.ofMinutes(Math.max(1, radiusSessionMaxAgeMinutes));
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
            log.warn("IP pool {} ({}) has an unusable subnet '{}': {}", pool.poolId(), pool.poolName(),
                    pool.subnet(), ex.getMessage());
            return invalidSubnet(pool);
        }

        PoolProbeResult result = probe(pool);
        int rawUsed;
        boolean stale;
        Instant lastProbedAt;
        if (result.status() == PoolProbeResult.Status.OK) {
            // A live sample is the truth, even when lower than the stored counter (no ratchet).
            rawUsed = CidrMath.countAssignableInUse(pool.subnet(), pool.gateway(), result.addresses());
            stale = false;
            lastProbedAt = result.sampledAt();
            persistCounters(pool, totalIps, rawUsed, result.sampledAt());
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

    private PoolProbeResult probe(NetworkIpPoolRow pool) {
        Instant now = clock.instant();
        String type = pool.serviceType() == null ? "" : pool.serviceType().toUpperCase();
        switch (type) {
            case "PPPOE_WAN":
                if (pool.networkDeviceId() == null && pool.companyId() == null) {
                    return PoolProbeResult.noDevice(SOURCE_RADIUS, PoolProbeResult.NO_NAS_SCOPE, now);
                }
                LocalDateTime freshSince = LocalDateTime.ofInstant(now, BusinessTime.EAT_ZONE).minus(radiusSessionMaxAge);
                return dbProbe(SOURCE_RADIUS, now, () -> poolRepository.findActiveRadiusFramedIps(pool.subnet(),
                        pool.networkDeviceId(), pool.networkDeviceId() == null ? pool.companyId() : null, freshSince));
            case "WIREGUARD":
                return dbProbe(SOURCE_WIREGUARD, now, () -> poolRepository.findEnabledWireGuardPeerIps().stream()
                        .map(NetworkIpPoolService::stripPrefix).toList());
            default:
                return routerProbe(pool, now);
        }
    }

    /** One probe per device, cached: OK results for routerOkTtl, failures for routerFailureTtl. */
    private PoolProbeResult routerProbe(NetworkIpPoolRow pool, Instant now) {
        Long deviceId = pool.networkDeviceId();
        if (deviceId == null) {
            return PoolProbeResult.noDevice(MikrotikNetworkIpPoolLeaseProbe.SOURCE, now);
        }
        PoolProbeResult cached = deviceProbeCache.get(deviceId);
        if (cached != null) {
            Duration ttl = cached.status() == PoolProbeResult.Status.OK ? routerOkTtl : routerFailureTtl;
            if (Duration.between(cached.sampledAt(), now).compareTo(ttl) < 0) {
                return cached;
            }
        }
        PoolProbeResult live = leaseProbe.probeLeases(pool);
        // Stamp with this service's clock so TTLs and lastProbedAt agree.
        live = new PoolProbeResult(live.status(), live.addresses(), live.source(), live.error(), now);
        deviceProbeCache.put(deviceId, live);
        return live;
    }

    private static PoolProbeResult dbProbe(String source, Instant now, Supplier<List<String>> query) {
        try {
            return PoolProbeResult.ok(source, query.get(), now);
        } catch (DataAccessException ex) {
            log.warn("IP pool usage query failed ({}): {}", source, ex.getMostSpecificCause().getMessage());
            return PoolProbeResult.failed(source, PoolProbeResult.USAGE_QUERY_FAILED, now);
        }
    }

    /**
     * Stores the live counters as the fallback for later failed probes. Skipped when
     * nothing changed and the stored sample is younger than UNCHANGED_REWRITE_INTERVAL,
     * so a busy list does not rewrite every row on every GET.
     */
    private void persistCounters(NetworkIpPoolRow pool, int totalIps, int rawUsed, Instant sampledAt) {
        boolean unchanged = Objects.equals(pool.storedTotalIps(), totalIps) && Objects.equals(pool.storedUsedIps(), rawUsed);
        boolean recent = pool.lastProbedAt() != null
                && Duration.between(pool.lastProbedAt().toInstant(), sampledAt).compareTo(UNCHANGED_REWRITE_INTERVAL) < 0;
        if (unchanged && recent) {
            return;
        }
        try {
            poolRepository.updateProbeCounters(pool.poolId(), totalIps, rawUsed, sampledAt);
        } catch (DataAccessException ex) {
            // The response is still correct (it is the live value); only the fallback copy is behind.
            log.warn("Could not store probe counters for pool {}: {}", pool.poolName(), ex.getMostSpecificCause().getMessage());
        }
    }

    private IpPoolResponse invalidSubnet(NetworkIpPoolRow pool) {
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
                .probeError(PoolProbeResult.INVALID_SUBNET)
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
}
