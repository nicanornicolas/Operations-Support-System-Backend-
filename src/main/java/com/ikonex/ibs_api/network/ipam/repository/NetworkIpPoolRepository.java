package com.ikonex.ibs_api.network.ipam.repository;

import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class NetworkIpPoolRepository {

    /**
     * Strict dotted-quad. radacct.framedipaddress is varchar in this schema, so the
     * inet cast is only evaluated behind this guard (CASE keeps the planner from
     * casting a row the regex rejected).
     */
    static final String IPV4_REGEX =
            "^((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])$";

    private final JdbcTemplate jdbcTemplate;

    /**
     * Pools visible to {@code companyScope}: owner = COALESCE(pool.company_id,
     * device.company_id). A null scope (unscoped SYSADMIN) returns every pool,
     * including unowned ones; a scoped caller never sees unowned pools.
     */
    public List<NetworkIpPoolRow> findAllOrdered(String companyScope) {
        List<Object> params = new ArrayList<>();
        String where = "";
        if (companyScope != null) {
            where = " WHERE COALESCE(p.company_id, nd.company_id) = ?";
            params.add(companyScope);
        }
        String sql = """
                SELECT p.pool_id,
                       p.pool_name,
                       p.subnet::text AS subnet,
                       host(p.gateway) AS gateway,
                       p.service_type::text AS service_type,
                       p.network_device_id,
                       nd.name AS device_name,
                       COALESCE(nd.vpn_ip, nd.ip_address) AS device_ip_address,
                       nd.port AS device_port,
                       nd.username AS device_username,
                       nd.password AS device_password,
                       p.total_ips,
                       p.used_ips,
                       p.last_probed_at,
                       COALESCE(p.company_id, nd.company_id) AS company_id
                FROM network_ip_pool p
                LEFT JOIN network_device nd ON nd.id = p.network_device_id
                """ + where + " ORDER BY p.pool_name ASC, p.pool_id ASC";
        return jdbcTemplate.query(sql, (rs, rowNum) -> new NetworkIpPoolRow(
                rs.getLong("pool_id"),
                rs.getString("pool_name"),
                rs.getString("subnet"),
                rs.getString("gateway"),
                rs.getString("service_type"),
                rs.getObject("network_device_id") != null ? rs.getLong("network_device_id") : null,
                rs.getString("device_name"),
                rs.getString("device_ip_address"),
                rs.getObject("device_port") != null ? rs.getInt("device_port") : null,
                rs.getString("device_username"),
                rs.getString("device_password"),
                rs.getInt("total_ips"),
                rs.getInt("used_ips"),
                rs.getObject("last_probed_at", OffsetDateTime.class),
                rs.getString("company_id")
        ), params.toArray());
    }

    /** Written only after a successful live probe: a failed probe never touches the stored counters. */
    public void updateProbeCounters(long poolId, int totalIps, int usedIps, Instant probedAt) {
        jdbcTemplate.update("""
                UPDATE network_ip_pool
                   SET total_ips = ?,
                       used_ips = ?,
                       last_probed_at = ?
                 WHERE pool_id = ?
                """, totalIps, usedIps, OffsetDateTime.ofInstant(probedAt, ZoneOffset.UTC), poolId);
    }

    /**
     * Framed IPv4 addresses of open RADIUS accounting sessions (acctstoptime IS NULL)
     * inside {@code subnet}. Closed sessions and malformed addresses never count.
     */
    public List<String> findActiveRadiusFramedIps(String subnet) {
        return jdbcTemplate.queryForList("""
                SELECT DISTINCT framedipaddress
                  FROM radacct
                 WHERE acctstoptime IS NULL
                   AND framedipaddress ~ ?
                   AND (CASE WHEN framedipaddress ~ ? THEN CAST(framedipaddress AS inet) END) << CAST(? AS cidr)
                """, String.class, IPV4_REGEX, IPV4_REGEX, subnet);
    }

    /**
     * Tunnel addresses of enabled WireGuard peers. Enabled means: network_device.active
     * is true, a public key is registered, and wireguard_status is not DISABLED,
     * REMOVED or REVOKED (REGISTERED and PROVISIONED both hold a tunnel address).
     * Subnet membership is applied by the caller.
     */
    public List<String> findEnabledWireGuardPeerIps() {
        return jdbcTemplate.queryForList("""
                SELECT vpn_ip
                  FROM network_device
                 WHERE active = TRUE
                   AND wireguard_public_key IS NOT NULL
                   AND btrim(wireguard_public_key) <> ''
                   AND vpn_ip IS NOT NULL
                   AND UPPER(COALESCE(wireguard_status, '')) NOT IN ('DISABLED', 'REMOVED', 'REVOKED')
                """, String.class);
    }
}
