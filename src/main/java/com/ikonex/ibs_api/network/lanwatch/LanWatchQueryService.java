package com.ikonex.ibs_api.network.lanwatch;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.lanwatch.LanWatchDtos.AccessPoint;
import com.ikonex.ibs_api.network.lanwatch.LanWatchDtos.HistoryPoint;
import com.ikonex.ibs_api.network.lanwatch.LanWatchDtos.RouterLanHealth;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/** Reads of the customer network watch, limited to the company the caller may see. */
@Service
@RequiredArgsConstructor
public class LanWatchQueryService {

    private final JdbcTemplate jdbcTemplate;

    /** An access point that sent nothing for this long is reported as not seen. */
    @Value("${lan-watch.not-seen-after-minutes:15}")
    private int notSeenAfterMinutes;

    /** A device stays flagged as a DHCP server for this long after the router last reported it. */
    @Value("${lan-watch.dhcp-flag-minutes:20}")
    private int dhcpFlagMinutes;

    /** Sign-in health compares the latest check with one about this many minutes older. */
    @Value("${lan-watch.sign-in-window-minutes:10}")
    private int signInWindowMinutes;

    /** A check older than this is not trusted: the status becomes UNKNOWN. */
    @Value("${lan-watch.stale-after-minutes:15}")
    private int staleAfterMinutes;

    /**
     * @param companyCode limit to one company; null for all (platform administrators)
     * @param routerId    limit to one router; null for all with at least one check
     */
    public List<RouterLanHealth> overview(String companyCode, Long routerId) {
        return jdbcTemplate.query("""
                SELECT r.idxno, r.name, r.company_id, last.ok, last.error, good.checked_at,
                       good.hotspot_hosts, good.foreign_hosts, good.rogue_dhcp_servers,
                       good.radius_requests, good.radius_accepts, good.radius_rejects, good.radius_timeouts,
                       good.radius_bad_replies, good.radius_note,
                       ref.radius_requests AS ref_requests, ref.radius_accepts AS ref_accepts,
                       ref.radius_rejects AS ref_rejects, ref.radius_timeouts AS ref_timeouts,
                       ref.radius_bad_replies AS ref_bad_replies,
                       COALESCE(ap.seen, 0) AS ap_seen, COALESCE(ap.not_seen, 0) AS ap_not_seen,
                       (good.checked_at IS NULL OR good.checked_at < now() - make_interval(mins => ?)) AS stale
                FROM network_routers r
                JOIN LATERAL (
                    SELECT s.ok, s.error FROM router_lan_scans s
                    WHERE s.router_idxno = r.idxno ORDER BY s.checked_at DESC LIMIT 1
                ) last ON TRUE
                LEFT JOIN LATERAL (
                    SELECT s.checked_at, s.hotspot_hosts, s.foreign_hosts, s.rogue_dhcp_servers,
                           s.radius_requests, s.radius_accepts, s.radius_rejects, s.radius_timeouts,
                           s.radius_bad_replies, s.radius_note
                    FROM router_lan_scans s
                    WHERE s.router_idxno = r.idxno AND s.ok ORDER BY s.checked_at DESC LIMIT 1
                ) good ON TRUE
                -- the reading to compare with: the newest one at least the window older than the
                -- latest, and no older than an hour (a longer gap says nothing about now)
                LEFT JOIN LATERAL (
                    SELECT s.radius_requests, s.radius_accepts, s.radius_rejects, s.radius_timeouts, s.radius_bad_replies
                    FROM router_lan_scans s
                    WHERE s.router_idxno = r.idxno AND s.ok AND s.radius_requests IS NOT NULL
                      AND s.checked_at <= good.checked_at - make_interval(mins => ?)
                      AND s.checked_at >= good.checked_at - interval '1 hour'
                    ORDER BY s.checked_at DESC LIMIT 1
                ) ref ON TRUE
                LEFT JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE a.last_seen_at >= now() - make_interval(mins => ?)) AS seen,
                           count(*) FILTER (WHERE a.last_seen_at < now() - make_interval(mins => ?)) AS not_seen
                    FROM router_access_points a
                    WHERE a.router_idxno = r.idxno AND a.watched
                ) ap ON TRUE
                WHERE (CAST(? AS varchar) IS NULL OR lower(r.company_id) = lower(CAST(? AS varchar)))
                  AND (CAST(? AS bigint) IS NULL OR r.idxno = CAST(? AS bigint))
                  AND COALESCE(r.node_status, '') <> 'RETIRED'
                ORDER BY COALESCE(good.rogue_dhcp_servers, 0) DESC, COALESCE(good.foreign_hosts, 0) DESC, r.name
                """, (rs, i) -> {
            boolean ok = rs.getBoolean("ok");
            boolean stale = rs.getBoolean("stale");
            Integer foreign = (Integer) rs.getObject("foreign_hosts");
            Integer rogue = (Integer) rs.getObject("rogue_dhcp_servers");
            int notSeen = rs.getInt("ap_not_seen");
            RadiusHealth.Verdict signIn = RadiusHealth.judge(
                    counters(rs, "radius_requests", "radius_accepts", "radius_rejects", "radius_timeouts", "radius_bad_replies"),
                    counters(rs, "ref_requests", "ref_accepts", "ref_rejects", "ref_timeouts", "ref_bad_replies"),
                    rs.getString("radius_note"));
            boolean signInBroken = signIn.status() == RadiusHealth.Status.NOT_WORKING
                    || signIn.status() == RadiusHealth.Status.NOT_SET_UP;
            String status = stale ? "UNKNOWN"
                    : signInBroken || (rogue != null && rogue > 0) || (foreign != null && foreign > 0) || notSeen > 0
                    ? "ATTENTION"
                    : "OK";
            String note = rs.getString("radius_note");
            return new RouterLanHealth(rs.getLong("idxno"), rs.getString("name"), rs.getString("company_id"), status,
                    instant(rs, "checked_at"), ok ? null : rs.getString("error"),
                    (Integer) rs.getObject("hotspot_hosts"), foreign, rogue,
                    rs.getInt("ap_seen"), notSeen, notSeenAfterMinutes,
                    signIn.status().name(), signIn.answered(), signIn.unanswered(),
                    RadiusHealth.NO_RADIUS_ENTRY.equals(note) ? null : note, signInWindowMinutes);
        }, staleAfterMinutes, signInWindowMinutes, notSeenAfterMinutes, notSeenAfterMinutes,
                companyCode, companyCode, routerId, routerId);
    }

    public List<AccessPoint> accessPoints(long routerId) {
        return jdbcTemplate.query("""
                SELECT a.*,
                       (a.last_seen_at < now() - make_interval(mins => ?)) AS silent,
                       (a.dhcp_server_seen_at >= now() - make_interval(mins => ?)) AS dhcp_now
                FROM router_access_points a
                WHERE a.router_idxno = ?
                ORDER BY (a.dhcp_server_seen_at >= now() - make_interval(mins => ?)) DESC NULLS LAST,
                         a.watched DESC, a.label NULLS LAST, a.mac_address
                """, (rs, i) -> toAccessPoint(rs), notSeenAfterMinutes, dhcpFlagMinutes, routerId, dhcpFlagMinutes);
    }

    /** Hourly worst case, so a problem that came and went inside the hour still shows. */
    public List<HistoryPoint> history(long routerId, int hours) {
        int span = Math.max(1, Math.min(hours, 24 * 30));
        return jdbcTemplate.query("""
                SELECT date_trunc('hour', checked_at) AS at, max(hotspot_hosts) AS hosts,
                       max(foreign_hosts) AS foreign_hosts, max(rogue_dhcp_servers) AS rogue
                FROM router_lan_scans
                WHERE router_idxno = ? AND ok AND checked_at >= now() - make_interval(hours => ?)
                GROUP BY 1 ORDER BY 1
                """, (rs, i) -> new HistoryPoint(instant(rs, "at"), (Integer) rs.getObject("hosts"),
                (Integer) rs.getObject("foreign_hosts"), (Integer) rs.getObject("rogue")), routerId, span);
    }

    /** Router that owns the access point, or 404. */
    public long routerOf(long accessPointId) {
        List<Long> rows = jdbcTemplate.queryForList(
                "SELECT router_idxno FROM router_access_points WHERE id = ?", Long.class, accessPointId);
        if (rows.isEmpty()) {
            throw new ApiException("Access point not found", HttpStatus.NOT_FOUND);
        }
        return rows.get(0);
    }

    public AccessPoint update(long accessPointId, String label, Boolean watched, String actor) {
        String cleaned = label == null ? null : label.trim();
        if (cleaned != null && cleaned.length() > 120) {
            throw new ApiException("The name can be at most 120 characters.", HttpStatus.BAD_REQUEST);
        }
        jdbcTemplate.update("""
                UPDATE router_access_points
                SET label = CASE WHEN ? THEN NULLIF(?, '') ELSE label END,
                    watched = COALESCE(?, watched),
                    updated_by = ?, updated_at = now()
                WHERE id = ?
                """, label != null, cleaned, watched, actor, accessPointId);
        return jdbcTemplate.query("""
                SELECT a.*,
                       (a.last_seen_at < now() - make_interval(mins => ?)) AS silent,
                       (a.dhcp_server_seen_at >= now() - make_interval(mins => ?)) AS dhcp_now
                FROM router_access_points a WHERE a.id = ?
                """, (rs, i) -> toAccessPoint(rs), notSeenAfterMinutes, dhcpFlagMinutes, accessPointId)
                .stream().findFirst()
                .orElseThrow(() -> new ApiException("Access point not found", HttpStatus.NOT_FOUND));
    }

    private AccessPoint toAccessPoint(ResultSet rs) throws SQLException {
        boolean watched = rs.getBoolean("watched");
        String status = !watched ? "IGNORED" : rs.getBoolean("silent") ? "NOT_SEEN" : "SEEN";
        return new AccessPoint(rs.getLong("id"), rs.getLong("router_idxno"), rs.getString("mac_address"),
                rs.getString("vendor"), rs.getString("label"), watched, status, rs.getBoolean("dhcp_now"),
                instant(rs, "dhcp_server_seen_at"), rs.getString("on_interface"),
                instant(rs, "first_seen_at"), instant(rs, "last_seen_at"));
    }

    private static RadiusHealth.Counters counters(ResultSet rs, String requests, String accepts, String rejects,
                                                  String timeouts, String badReplies) throws SQLException {
        if (rs.getObject(requests) == null) {
            return null;
        }
        return new RadiusHealth.Counters(rs.getLong(requests), rs.getLong(accepts), rs.getLong(rejects),
                rs.getLong(timeouts), rs.getLong(badReplies));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
