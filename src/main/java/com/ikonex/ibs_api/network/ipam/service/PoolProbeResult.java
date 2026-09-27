package com.ikonex.ibs_api.network.ipam.service;

import java.time.Instant;
import java.util.List;

/**
 * Outcome of one live usage sample.
 *
 * @param status    OK: {@code addresses} is a complete live sample. FAILED: the source
 *                  could not be read. NO_DEVICE: nothing to probe (no linked router
 *                  with credentials, or no NAS scope for a PPPoE pool).
 * @param addresses in-use addresses reported by the source (unfiltered by subnet; the
 *                  caller applies the pool's CIDR rules). Empty unless OK.
 * @param source    what was read, e.g. MIKROTIK_DHCP_LEASES.
 * @param error     a fixed error code when not OK (see constants), else null. Never a
 *                  driver/exception message, address or credential.
 * @param sampledAt when the sample was taken.
 */
public record PoolProbeResult(Status status, List<String> addresses, String source, String error, Instant sampledAt) {

    public enum Status { OK, FAILED, NO_DEVICE }

    /** TCP connect/read timed out, refused, or no route. */
    public static final String ROUTER_UNREACHABLE = "ROUTER_UNREACHABLE";
    /** The router rejected the stored API credentials. */
    public static final String ROUTER_AUTH_FAILED = "ROUTER_AUTH_FAILED";
    /** Any other router-side failure. */
    public static final String PROBE_FAILED = "PROBE_FAILED";
    /** The database usage query failed (PPPoE / WireGuard). */
    public static final String USAGE_QUERY_FAILED = "USAGE_QUERY_FAILED";
    /** No router with API credentials is linked to the pool. */
    public static final String POOL_NOT_LINKED = "POOL_NOT_LINKED";
    /** PPPoE pool with neither a linked router nor an owning company: no NAS to count. */
    public static final String NO_NAS_SCOPE = "NO_NAS_SCOPE";
    /** The pool's subnet is not a valid IPv4 CIDR. */
    public static final String INVALID_SUBNET = "INVALID_SUBNET";

    public static PoolProbeResult ok(String source, List<String> addresses, Instant sampledAt) {
        return new PoolProbeResult(Status.OK, List.copyOf(addresses), source, null, sampledAt);
    }

    public static PoolProbeResult failed(String source, String errorCode, Instant sampledAt) {
        return new PoolProbeResult(Status.FAILED, List.of(), source, errorCode, sampledAt);
    }

    public static PoolProbeResult noDevice(String source, Instant sampledAt) {
        return noDevice(source, POOL_NOT_LINKED, sampledAt);
    }

    public static PoolProbeResult noDevice(String source, String errorCode, Instant sampledAt) {
        return new PoolProbeResult(Status.NO_DEVICE, List.of(), source, errorCode, sampledAt);
    }
}
