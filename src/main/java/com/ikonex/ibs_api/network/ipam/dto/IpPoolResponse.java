package com.ikonex.ibs_api.network.ipam.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * IP pool utilization (BACKEND_API_CONCERNS #18). The first eight fields are the
 * original contract and keep their names; the rest are additive.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = """
        IP pool utilization.

        What counts as USED (usedIps / rawUsedIps), by pool serviceType:
        - HOTSPOT, TV, LOOPBACK: DHCP leases on the pool's router (/ip/dhcp-server/lease) whose status is bound and \
        that are not disabled. Expired, waiting, offered and disabled leases do NOT count. A static binding counts only \
        while it is bound.
        - PPPOE_WAN: distinct framed IPv4 addresses of live RADIUS sessions: acctstoptime IS NULL, last interim update \
        (or start) within the last 60 minutes (ibs.ipam.radius-session-max-age-minutes; 12x the 5-minute interim the \
        platform configures on routers), and reported by a NAS in the pool's scope: the pool's linked router \
        (ip_address or vpn_ip), or, when the pool has no router, any router of the pool's company. Closed sessions, \
        stale open rows and other companies' sessions do NOT count. A PPPoE pool with neither a router nor a company \
        reports NO_DEVICE / NO_NAS_SCOPE.
        - WIREGUARD: distinct tunnel addresses (network_device.vpn_ip) of enabled peers: device active, public key \
        registered, wireguard_status not DISABLED/REMOVED/REVOKED. REGISTERED and PROVISIONED peers count.
        In every case only distinct addresses inside the subnet that are assignable (not network, broadcast or gateway) \
        count. Database reservations other than the WireGuard peer table are not consulted. There is no exclusion or \
        quarantine list in the schema: nothing is subtracted for it.

        CAPACITY (totalIps): subnet size minus network and broadcast (not on /31 or /32), minus the gateway when one is \
        configured and assignable. /30 with gateway = 1, /31 = 2, /32 = 1.

        FRESHNESS: every GET samples live. Routers are probed once per device (not per pool) with a 3 s connect/read \
        timeout; a successful router sample is reused for up to 30 s and a failure for 15 s, so an unreachable router \
        costs one timeout per 15 s, not one per pool per request. probeStatus OK: counts are live and lastProbedAt is \
        the sample time. FAILED or NO_DEVICE: usedIps is the last successfully sampled value stored in the database, \
        stale = true, probeError carries a fixed code, and the stored value is NOT updated. INVALID_SUBNET: the pool's \
        subnet cannot be parsed; all counts are 0 and the other pools are unaffected.

        probeError codes: ROUTER_UNREACHABLE (timeout, refused, no route), ROUTER_AUTH_FAILED (router rejected the \
        stored API credentials), PROBE_FAILED (other router error), USAGE_QUERY_FAILED (database query failed), \
        POOL_NOT_LINKED (no router with credentials linked), NO_NAS_SCOPE (PPPoE pool with no router and no company), \
        INVALID_SUBNET. Details are only in the server log, keyed by the X-Request-Id.

        INVARIANTS: availableIps = totalIps - usedIps; 0 <= utilizationPercentage <= 100; usedIps <= totalIps. When \
        more addresses are in use than capacity (e.g. a misconfigured router), usedIps is capped at totalIps, \
        rawUsedIps carries the real count and overCapacity = true.""")
public class IpPoolResponse {

    private String poolName;

    @Schema(description = "IPv4 CIDR.", example = "10.50.50.0/24")
    private String subnet;

    @Schema(description = "Gateway address, excluded from capacity.", nullable = true, example = "10.50.50.1")
    private String gateway;

    @Schema(description = "Assignable addresses (see capacity rule).", example = "253")
    private Integer totalIps;

    @Schema(description = "min(rawUsedIps, totalIps).", example = "42")
    private Integer usedIps;

    @Schema(description = "totalIps - usedIps. Never negative.", example = "211")
    private Integer availableIps;

    @Schema(description = "usedIps / totalIps * 100, one decimal, clamped to 0..100. 100 when totalIps is 0 and "
            + "rawUsedIps > 0.", example = "16.6")
    private Double utilizationPercentage;

    @Schema(allowableValues = {"HOTSPOT", "PPPOE_WAN", "WIREGUARD", "TV", "LOOPBACK"})
    private String serviceType;

    // ---- additive fields -------------------------------------------------

    private Long poolId;

    @Schema(description = "Actual in-use count before capping. May exceed totalIps.", example = "42")
    private Integer rawUsedIps;

    @Schema(description = "True when rawUsedIps > totalIps.")
    private Boolean overCapacity;

    @Schema(description = "Outcome of this request's live probe.",
            allowableValues = {"OK", "FAILED", "NO_DEVICE", "INVALID_SUBNET"})
    private String probeStatus;

    @Schema(description = "True when usedIps is not from a live sample taken for this response window.")
    private Boolean stale;

    @Schema(description = "Fixed code saying why the data is not live. Null when probeStatus is OK.", nullable = true,
            allowableValues = {"ROUTER_UNREACHABLE", "ROUTER_AUTH_FAILED", "PROBE_FAILED", "USAGE_QUERY_FAILED",
                    "POOL_NOT_LINKED", "NO_NAS_SCOPE", "INVALID_SUBNET"})
    private String probeError;

    @Schema(description = "When the used count was last sampled successfully. UTC instant. Null if never.",
            nullable = true, example = "2026-09-26T05:13:50Z")
    private Instant lastProbedAt;

    @Schema(description = "Where usedIps comes from.",
            allowableValues = {"MIKROTIK_DHCP_LEASES", "RADIUS_ACTIVE_SESSIONS", "WIREGUARD_PEERS"})
    private String usageSource;
}
