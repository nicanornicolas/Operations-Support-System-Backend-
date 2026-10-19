package com.ikonex.ibs_api.network.uplink;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads and writes of router uplink checks. Writes run under the router's company. */
@Repository
@RequiredArgsConstructor
public class UplinkStore {

    static final int KEEP_DAYS = 14;

    private final JdbcTemplate jdbc;

    /** RADIUS activity of one NAS address: time since its last accounting, customers online now. */
    public record RadiusActivity(Duration age, int online) {
    }

    /** One stored check, as the API returns it. */
    public record Check(long routerId, String routerName, String companyId, Instant checkedAt, String checkKind,
                        String checkedBy, String status, String reason, String tunnelIp, String publicIp,
                        String provider, Integer handshakeAgeS, Integer radiusAgeS, Integer radiusOnline,
                        Boolean defaultRouteOk, Boolean wanRunning, Integer pingLossPct, Integer pingAvgMs,
                        Long wanRxBps, Long wanTxBps, String probeError,
                        Integer failedPurchases24h, Integer unconfirmedPurchases24h) {
    }

    /**
     * Per NAS address with accounting in the last two days: seconds since it last reported
     * (start, interim or stop), and its open sessions updated within the last 15 minutes. radacct
     * times are local (EAT) without a zone, so they are compared with LOCALTIMESTAMP.
     */
    public Map<String, RadiusActivity> radiusByNas() {
        Map<String, RadiusActivity> out = new HashMap<>();
        jdbc.query("""
                SELECT split_part(CAST(nasipaddress AS varchar), '/', 1) AS nas,
                       EXTRACT(EPOCH FROM LOCALTIMESTAMP - max(GREATEST(acctstarttime, acctupdatetime, acctstoptime)))::bigint AS age_s,
                       count(*) FILTER (WHERE acctstoptime IS NULL
                                        AND COALESCE(acctupdatetime, acctstarttime) > LOCALTIMESTAMP - interval '15 minutes') AS online
                FROM radacct
                WHERE acctstarttime > LOCALTIMESTAMP - interval '2 days'
                   OR acctupdatetime > LOCALTIMESTAMP - interval '2 days'
                GROUP BY 1
                """, rs -> {
            long age = rs.getLong("age_s");
            out.put(rs.getString("nas"), new RadiusActivity(Duration.ofSeconds(Math.max(0, age)), rs.getInt("online")));
        });
        return out;
    }

    /** Must run under the router's company (row security and the tenant stamp). */
    public void record(Check c) {
        jdbc.update("""
                INSERT INTO router_uplink_checks (company_id, router_idxno, checked_at, check_kind, checked_by, status,
                    reason, tunnel_ip, public_ip, provider, handshake_age_s, radius_age_s, radius_online,
                    default_route_ok, wan_running, ping_loss_pct, ping_avg_ms, wan_rx_bps, wan_tx_bps, probe_error)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, c.companyId(), c.routerId(), Timestamp.from(c.checkedAt()), c.checkKind(), c.checkedBy(),
                c.status(), cut(c.reason(), 300), c.tunnelIp(), c.publicIp(), cut(c.provider(), 120),
                c.handshakeAgeS(), c.radiusAgeS(), c.radiusOnline(), c.defaultRouteOk(), c.wanRunning(),
                c.pingLossPct(), c.pingAvgMs(), c.wanRxBps(), c.wanTxBps(), cut(c.probeError(), 300));
    }

    /** Must run under the router's company. */
    public int prune(long routerId) {
        return jdbc.update("DELETE FROM router_uplink_checks WHERE router_idxno = ? AND checked_at < now() - make_interval(days => ?)",
                routerId, KEEP_DAYS);
    }

    /**
     * The latest check of every router in scope, worst first, with its failed and unconfirmed
     * hotspot purchases of the last 24 hours (unconfirmed = still PENDING after 10 minutes).
     * Purchases are matched to the router through the device that shares its tunnel address.
     *
     * @param companyCode one company; null for all (platform administrators)
     */
    public List<Check> latest(String companyCode, Long routerId) {
        return jdbc.query("""
                SELECT r.idxno AS router_id, r.name AS router_name, c.*,
                       (SELECT count(*) FROM hotspot_session hs JOIN network_device nd ON nd.id = hs.device_id
                         WHERE (nd.vpn_ip = r.vpn_ip OR nd.ip_address = r.vpn_ip)
                           AND hs.created_at > LOCALTIMESTAMP - interval '24 hours'
                           AND hs.session_status = 'FAILED') AS failed_24h,
                       (SELECT count(*) FROM hotspot_session hs JOIN network_device nd ON nd.id = hs.device_id
                         WHERE (nd.vpn_ip = r.vpn_ip OR nd.ip_address = r.vpn_ip)
                           AND hs.created_at > LOCALTIMESTAMP - interval '24 hours'
                           AND hs.created_at < LOCALTIMESTAMP - interval '10 minutes'
                           AND hs.session_status = 'PENDING') AS unconfirmed_24h
                FROM network_routers r
                JOIN LATERAL (
                    SELECT * FROM router_uplink_checks u
                    WHERE u.router_idxno = r.idxno ORDER BY u.checked_at DESC LIMIT 1
                ) c ON TRUE
                WHERE (CAST(? AS varchar) IS NULL OR lower(r.company_id) = lower(CAST(? AS varchar)))
                  AND (CAST(? AS bigint) IS NULL OR r.idxno = CAST(? AS bigint))
                  -- customer equipment (CPE) is not a site router; checks stored before 19 Oct are hidden
                  AND COALESCE(upper(r.router_role), '') <> 'CPE'
                  AND COALESCE(upper(r.node_status), '') <> 'RETIRED'
                ORDER BY CASE c.status WHEN 'DOWN' THEN 0 WHEN 'TUNNEL_FAULT' THEN 1 WHEN 'DEGRADED' THEN 2
                                       WHEN 'UNKNOWN' THEN 3 ELSE 4 END, r.name
                """, (rs, i) -> check(rs, true), companyCode, companyCode, routerId, routerId);
    }

    /** One router's checks over the last {@code hours} (1 to 336), newest first. */
    public List<Check> history(long routerId, int hours) {
        int h = Math.max(1, Math.min(hours, KEEP_DAYS * 24));
        return jdbc.query("""
                SELECT u.router_idxno AS router_id, r.name AS router_name, u.*
                FROM router_uplink_checks u JOIN network_routers r ON r.idxno = u.router_idxno
                WHERE u.router_idxno = ? AND u.checked_at > now() - make_interval(hours => ?)
                ORDER BY u.checked_at DESC
                """, (rs, i) -> check(rs, false), routerId, h);
    }

    private static Check check(ResultSet rs, boolean withPurchases) throws SQLException {
        return new Check(rs.getLong("router_id"), rs.getString("router_name"), rs.getString("company_id"),
                rs.getTimestamp("checked_at").toInstant(), rs.getString("check_kind"), rs.getString("checked_by"),
                rs.getString("status"), rs.getString("reason"), rs.getString("tunnel_ip"), rs.getString("public_ip"),
                rs.getString("provider"), integer(rs, "handshake_age_s"), integer(rs, "radius_age_s"),
                integer(rs, "radius_online"), bool(rs, "default_route_ok"), bool(rs, "wan_running"),
                integer(rs, "ping_loss_pct"), integer(rs, "ping_avg_ms"), longValue(rs, "wan_rx_bps"),
                longValue(rs, "wan_tx_bps"), rs.getString("probe_error"),
                withPurchases ? rs.getInt("failed_24h") : null, withPurchases ? rs.getInt("unconfirmed_24h") : null);
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static Long longValue(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    private static Boolean bool(ResultSet rs, String column) throws SQLException {
        boolean v = rs.getBoolean(column);
        return rs.wasNull() ? null : v;
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
