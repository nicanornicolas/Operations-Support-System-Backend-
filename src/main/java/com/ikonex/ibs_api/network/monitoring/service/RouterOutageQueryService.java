package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.network.monitoring.dto.RouterOutageDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

/** Reads router outages recorded by {@link RouterOutageTracker}. */
@Service
@RequiredArgsConstructor
public class RouterOutageQueryService {

    private static final int MAX_ROWS = 200;

    private final JdbcTemplate jdbcTemplate;

    /**
     * @param companyCode limit to one company; null for all companies (platform administrators)
     * @param routerId    limit to one router; null for all
     * @param openOnly    only outages still in progress
     * @param days        how far back closed outages are listed (1-90); open ones are always listed
     */
    /** Company code that owns the outage, or null when there is no such outage. */
    public String companyOf(UUID outageId) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT COALESCE(company_id, '') FROM network_outages WHERE id = ?", String.class, outageId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<RouterOutageDTO> list(String companyCode, Long routerId, boolean openOnly, int days) {
        int span = Math.max(1, Math.min(days, 90));
        return jdbcTemplate.query("""
                SELECT o.id, o.router_idxno, r.name AS router_name, d.device_id, o.station_id, o.company_id,
                       o.status, o.cause, o.router_restarted, o.detected_by, o.reason,
                       o.credit_status, o.credited_sessions, o.credited_minutes, o.closed_by,
                       CASE WHEN o.outage_sms_at IS NULL THEN NULL ELSE o.outage_sms_count END AS outage_sms_count,
                       (o.started_at AT TIME ZONE 'Africa/Nairobi') AS started_at,
                       (o.resolved_at AT TIME ZONE 'Africa/Nairobi') AS resolved_at,
                       GREATEST(0, EXTRACT(EPOCH FROM (
                           COALESCE(o.resolved_at AT TIME ZONE 'Africa/Nairobi', now())
                           - (o.started_at AT TIME ZONE 'Africa/Nairobi'))))::bigint AS duration_seconds
                FROM network_outages o
                LEFT JOIN network_routers r ON r.idxno = o.router_idxno
                LEFT JOIN LATERAL (
                    SELECT min(nd.id) AS device_id FROM network_device nd
                    WHERE nd.router_id = o.router_idxno AND nd.active
                ) d ON TRUE
                WHERE o.status IN ('IN_PROGRESS', 'RESOLVED')
                  -- a retired router is not part of the network any more: its outages are not shown
                  AND COALESCE(r.node_status, '') <> 'RETIRED'
                  AND (CAST(? AS varchar) IS NULL OR lower(o.company_id) = lower(CAST(? AS varchar)))
                  AND (CAST(? AS bigint) IS NULL OR o.router_idxno = CAST(? AS bigint))
                  AND (o.status = 'IN_PROGRESS'
                       OR (NOT ? AND o.started_at >= (now() AT TIME ZONE 'Africa/Nairobi') - make_interval(days => ?)))
                ORDER BY (o.status = 'IN_PROGRESS') DESC, o.started_at DESC
                LIMIT ?
                """, (rs, i) -> {
            Timestamp resolved = rs.getTimestamp("resolved_at");
            String cause = rs.getString("cause");
            return RouterOutageDTO.builder()
                    .id(rs.getObject("id", UUID.class))
                    .routerId(rs.getLong("router_idxno"))
                    .routerName(rs.getString("router_name"))
                    .networkDeviceId((Long) rs.getObject("device_id"))
                    .stationId(rs.getString("station_id"))
                    .companyId(rs.getString("company_id"))
                    .status("IN_PROGRESS".equals(rs.getString("status")) ? "OPEN" : "CLOSED")
                    .startedAt(rs.getTimestamp("started_at").toInstant())
                    .resolvedAt(resolved != null ? resolved.toInstant() : null)
                    .durationSeconds(rs.getLong("duration_seconds"))
                    .cause(cause != null ? cause : "UNKNOWN")
                    .routerRestarted((Boolean) rs.getObject("router_restarted"))
                    .detectedBy(rs.getString("detected_by"))
                    .reason(rs.getString("reason"))
                    .creditStatus(rs.getString("credit_status") != null ? rs.getString("credit_status") : "PENDING")
                    .creditedSessions(rs.getInt("credited_sessions"))
                    .creditedMinutes(rs.getLong("credited_minutes"))
                    .outageSmsCount((Integer) rs.getObject("outage_sms_count"))
                    .closedBy(rs.getString("closed_by"))
                    .build();
        }, companyCode, companyCode, routerId, routerId, openOnly, span, MAX_ROWS);
    }
}
