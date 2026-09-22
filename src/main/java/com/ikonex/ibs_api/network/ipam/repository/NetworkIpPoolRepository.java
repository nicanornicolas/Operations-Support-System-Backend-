package com.ikonex.ibs_api.network.ipam.repository;

import com.ikonex.ibs_api.network.ipam.entity.NetworkIpPoolRow;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class NetworkIpPoolRepository {

    private final JdbcTemplate jdbcTemplate;

    public List<NetworkIpPoolRow> findAllOrdered() {
        String sql = """
                SELECT p.pool_id,
                       p.pool_name,
                       p.subnet::text AS subnet,
                       p.gateway::text AS gateway,
                       p.service_type::text AS service_type,
                       p.network_device_id,
                       nd.name AS device_name,
                       COALESCE(nd.vpn_ip, nd.ip_address) AS device_ip_address,
                       nd.port AS device_port,
                       nd.username AS device_username,
                       nd.password AS device_password,
                       p.total_ips,
                       p.used_ips,
                       p.last_probed_at
                FROM network_ip_pool p
                LEFT JOIN network_device nd ON nd.id = p.network_device_id
                ORDER BY p.pool_name ASC, p.pool_id ASC
                """;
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
                rs.getObject("last_probed_at", OffsetDateTime.class)
        ));
    }

    public void updateProbeCounters(long poolId, int totalIps, int usedIps, OffsetDateTime probedAt) {
        jdbcTemplate.update("""
                UPDATE network_ip_pool
                   SET total_ips = ?,
                       used_ips = ?,
                       last_probed_at = ?
                 WHERE pool_id = ?
                """, totalIps, usedIps, Timestamp.from(probedAt.toInstant()), poolId);
    }

    public int countEnabledWireGuardPeers() {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                  FROM network_device
                 WHERE wireguard_public_key IS NOT NULL
                   AND COALESCE(wireguard_status, '') NOT IN ('DISABLED', 'REMOVED')
                """, Integer.class);
        return count != null ? count : 0;
    }
}
