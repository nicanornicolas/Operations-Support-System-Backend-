package com.ikonex.ibs_api.network.ipam.service;

import java.time.Instant;
import java.util.List;

/**
 * Outcome of one live usage probe for one pool.
 *
 * @param status    OK: {@code addresses} is a complete live sample. FAILED: the source
 *                  could not be read; {@code error} says why. NO_DEVICE: the pool has no
 *                  reachable router configured, so there is nothing to probe.
 * @param addresses in-use addresses reported by the source (unfiltered by subnet; the
 *                  caller applies the pool's CIDR rules). Empty unless OK.
 * @param source    what was read, e.g. MIKROTIK_DHCP_LEASES.
 * @param error     short operator-facing reason when not OK, else null. Never SQL text.
 * @param sampledAt when the sample was taken.
 */
public record PoolProbeResult(Status status, List<String> addresses, String source, String error, Instant sampledAt) {

    public enum Status { OK, FAILED, NO_DEVICE }

    public static PoolProbeResult ok(String source, List<String> addresses, Instant sampledAt) {
        return new PoolProbeResult(Status.OK, List.copyOf(addresses), source, null, sampledAt);
    }

    public static PoolProbeResult failed(String source, String error, Instant sampledAt) {
        return new PoolProbeResult(Status.FAILED, List.of(), source, error, sampledAt);
    }

    public static PoolProbeResult noDevice(String source, Instant sampledAt) {
        return new PoolProbeResult(Status.NO_DEVICE, List.of(), source,
                "No router with API credentials is linked to this pool", sampledAt);
    }
}
