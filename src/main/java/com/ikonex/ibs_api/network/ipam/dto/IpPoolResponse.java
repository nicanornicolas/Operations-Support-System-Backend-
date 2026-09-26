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
        - PPPOE_WAN: distinct framed IPv4 addresses of open RADIUS sessions (radacct.acctstoptime IS NULL). Closed \
        sessions do NOT count.
        - WIREGUARD: distinct tunnel addresses (network_device.vpn_ip) of enabled peers: device active, public key \
        registered, wireguard_status not DISABLED/REMOVED/REVOKED. REGISTERED and PROVISIONED peers count.
        In every case only distinct addresses inside the subnet that are assignable (not network, broadcast or gateway) \
        count. Database reservations other than the WireGuard peer table are not consulted. There is no exclusion or \
        quarantine list in the schema: nothing is subtracted for it.

        CAPACITY (totalIps): subnet size minus network and broadcast (not on /31 or /32), minus the gateway when one is \
        configured and assignable. /30 with gateway = 1, /31 = 2, /32 = 1.

        FRESHNESS: every GET probes live. probeStatus OK: counts are live (router results may be reused for up to 30 s; \
        lastProbedAt is the sample time). FAILED or NO_DEVICE: usedIps is the last successfully probed value from the \
        database, stale = true, probeError says why, and the stored value is NOT updated. INVALID_SUBNET: the pool's \
        subnet cannot be parsed; all counts are 0 and the other pools are unaffected.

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

    @Schema(description = "Why the probe did not return live data. Null when probeStatus is OK.", nullable = true)
    private String probeError;

    @Schema(description = "When the used count was last sampled successfully. UTC instant. Null if never.",
            nullable = true, example = "2026-09-26T05:13:50Z")
    private Instant lastProbedAt;

    @Schema(description = "Where usedIps comes from.",
            allowableValues = {"MIKROTIK_DHCP_LEASES", "RADIUS_ACTIVE_SESSIONS", "WIREGUARD_PEERS"})
    private String usageSource;
}
