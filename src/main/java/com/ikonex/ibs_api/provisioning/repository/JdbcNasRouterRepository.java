package com.ikonex.ibs_api.provisioning.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class JdbcNasRouterRepository implements NasRouterRepository {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<NasRouterRawRow> findNasRouters() {
        return jdbcTemplate.query("""
                WITH ranked_match AS (
                    SELECT nd.id AS device_id, nr.idxno AS router_id, 1 AS rank
                    FROM network_device nd
                    JOIN network_routers nr ON nd.name = nr.name
                    UNION ALL
                    SELECT nd.id AS device_id, nr.idxno AS router_id, 2 AS rank
                    FROM network_device nd
                    JOIN network_routers nr
                      ON nr.management_ip IS NOT NULL
                     AND nd.ip_address IS NOT NULL
                     AND nr.management_ip ~ '^[0-9.]+$'
                     AND nd.ip_address ~ '^[0-9.]+$'
                     AND CAST(nr.management_ip AS inet) = CAST(nd.ip_address AS inet)
                ),
                best_match AS (
                    SELECT DISTINCT ON (device_id) device_id, router_id, rank
                    FROM ranked_match
                    ORDER BY device_id, rank ASC
                ),
                combined AS (
                    SELECT nd.id AS device_id,
                           nr.idxno AS router_id,
                           nd.name AS device_name,
                           nd.ip_address AS device_ip,
                           nd.vpn_ip AS device_vpn_ip,
                           nd.online AS device_online,
                           nd.uptime AS device_uptime,
                           nd.tunnel_authorized_ip AS tunnel_authorized_ip,
                           nd.winbox_tunnel_port AS winbox_tunnel_port,
                           nd.company_id AS device_company_id,
                           nd.station_id AS device_station_id,
                           nr.name AS router_name,
                           nr.ip_address AS router_ip,
                           nr.management_ip AS router_management_ip,
                           nr.vpn_ip AS router_vpn_ip,
                           nr.model AS router_model,
                           nr.serial_number AS router_serial_number,
                           nr.node_status AS router_node_status,
                           nr.uptime AS router_uptime,
                           nr.company_id AS router_company_id,
                           nr.station_idxno AS router_station_idxno
                    FROM network_device nd
                    LEFT JOIN best_match bm ON bm.device_id = nd.id
                    LEFT JOIN network_routers nr ON nr.idxno = bm.router_id
                    UNION ALL
                    SELECT NULL AS device_id,
                           nr.idxno AS router_id,
                           NULL AS device_name,
                           NULL AS device_ip,
                           NULL AS device_vpn_ip,
                           NULL AS device_online,
                           NULL AS device_uptime,
                           NULL AS tunnel_authorized_ip,
                           NULL AS winbox_tunnel_port,
                           NULL AS device_company_id,
                           NULL AS device_station_id,
                           nr.name AS router_name,
                           nr.ip_address AS router_ip,
                           nr.management_ip AS router_management_ip,
                           nr.vpn_ip AS router_vpn_ip,
                           nr.model AS router_model,
                           nr.serial_number AS router_serial_number,
                           nr.node_status AS router_node_status,
                           nr.uptime AS router_uptime,
                           nr.company_id AS router_company_id,
                           nr.station_idxno AS router_station_idxno
                    FROM network_routers nr
                    WHERE NOT EXISTS (
                        SELECT 1 FROM best_match bm WHERE bm.router_id = nr.idxno
                    )
                ),
                latest_snapshot AS (
                    SELECT DISTINCT ON (router_id)
                           router_id, cpu_usage, total_memory, free_memory, active_pppoe_sessions,
                           active_hotspot_sessions, uptime, latency_ms, created_at
                    FROM router_health_snapshots
                    -- an outage row carries no readings; the list shows the last real ones
                    WHERE reachable
                    ORDER BY router_id, created_at DESC
                ),
                active_radacct AS (
                    SELECT split_part(CAST(nasipaddress AS varchar), '/', 1) AS nas_ip, COUNT(*)::int AS active_sessions
                    FROM radacct
                    WHERE acctstoptime IS NULL
                    GROUP BY split_part(CAST(nasipaddress AS varchar), '/', 1)
                )
                SELECT c.router_id,
                       c.device_id,
                       COALESCE(c.device_name, c.router_name) AS name,
                       c.router_model AS model,
                       c.router_serial_number AS serial_number,
                       c.device_online,
                       c.router_node_status,
                       COALESCE(c.device_vpn_ip, c.router_vpn_ip, c.router_management_ip, c.device_ip, c.router_ip) AS management_ip,
                       COALESCE(c.tunnel_authorized_ip, c.device_vpn_ip, c.router_vpn_ip) AS winbox_tunnel_address,
                       c.winbox_tunnel_port,
                       s.active_pppoe_sessions AS snapshot_pppoe_sessions,
                       s.active_hotspot_sessions AS snapshot_hotspot_sessions,
                       COALESCE(ra_vpn.active_sessions, ra_ip.active_sessions, 0) AS fallback_active_sessions,
                       s.latency_ms AS latency_ms,
                       s.cpu_usage AS cpu_usage,
                       s.free_memory AS free_memory,
                       s.total_memory AS total_memory,
                       COALESCE(s.uptime, c.device_uptime, c.router_uptime) AS uptime,
                       s.created_at AS snapshot_at,
                       COALESCE(co.code, c.device_company_id, c.router_company_id) AS company_code,
                       st.name AS station_name
                FROM combined c
                -- router_health_snapshots.router_id is network_routers.idxno (RouterTelemetryWorker
                -- writes router.getIdxno()); joining it to the device id attached telemetry to
                -- whichever device happened to share the number.
                LEFT JOIN latest_snapshot s ON s.router_id = c.router_id
                LEFT JOIN active_radacct ra_vpn ON ra_vpn.nas_ip = COALESCE(c.device_vpn_ip, c.router_vpn_ip)
                LEFT JOIN active_radacct ra_ip ON ra_ip.nas_ip = COALESCE(c.device_ip, c.router_management_ip, c.router_ip)
                LEFT JOIN companies co
                  ON co.code = COALESCE(c.device_company_id, c.router_company_id)
                  OR CAST(co.id AS varchar) = COALESCE(c.device_company_id, c.router_company_id)
                LEFT JOIN stations st
                  ON st.idxno = COALESCE(
                       CASE WHEN c.device_station_id ~ '^[0-9]+$' THEN CAST(c.device_station_id AS bigint) END,
                       c.router_station_idxno
                     )
                ORDER BY COALESCE(c.device_name, c.router_name) ASC
                """, (rs, rowNum) -> {
            Timestamp snapshotAt = rs.getTimestamp("snapshot_at");
            return new NasRouterRawRow(
                    getLong(rs, "router_id"),
                    getLong(rs, "device_id"),
                    rs.getString("name"),
                    rs.getString("model"),
                    rs.getString("serial_number"),
                    getBoolean(rs, "device_online"),
                    rs.getString("router_node_status"),
                    rs.getString("management_ip"),
                    rs.getString("winbox_tunnel_address"),
                    getInteger(rs, "winbox_tunnel_port"),
                    getInteger(rs, "snapshot_pppoe_sessions"),
                    getInteger(rs, "snapshot_hotspot_sessions"),
                    getInteger(rs, "fallback_active_sessions"),
                    getInteger(rs, "cpu_usage"),
                    getInteger(rs, "latency_ms"),
                    getLong(rs, "free_memory"),
                    getLong(rs, "total_memory"),
                    rs.getString("uptime"),
                    snapshotAt == null ? null : snapshotAt.toLocalDateTime(),
                    rs.getString("company_code"),
                    rs.getString("station_name")
            );
        });
    }

    private static Long getLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer getInteger(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Boolean getBoolean(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        boolean value = rs.getBoolean(column);
        return rs.wasNull() ? null : value;
    }
}
