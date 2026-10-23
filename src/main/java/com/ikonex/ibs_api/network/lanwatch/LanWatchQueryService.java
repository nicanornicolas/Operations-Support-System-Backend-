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
    private final com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker radiusSecretTracker;

    /** An access point that sent nothing for this long is reported as not seen. */
    @Value("${lan-watch.not-seen-after-minutes:15}")
    private int notSeenAfterMinutes;

    /** A device stays flagged as a DHCP server for this long after the router last reported it. */
    @Value("${lan-watch.dhcp-flag-minutes:20}")
    private int dhcpFlagMinutes;

    /** Sign-in health compares the latest check with one about this many minutes older. */
    @Value("${lan-watch.sign-in-window-minutes:10}")
    private int signInWindowMinutes;

    /** A router clock further off than this is wrong (same setting as the scanner's correction). */
    @Value("${lan-watch.clock-tolerance-seconds:${LAN_WATCH_CLOCK_TOLERANCE_SECONDS:120}}")
    private int clockToleranceSeconds;

    /** A check older than this is not trusted: the status becomes UNKNOWN. */
    @Value("${lan-watch.stale-after-minutes:15}")
    private int staleAfterMinutes;

    /**
     * @param companyCode limit to one company; null for all (platform administrators)
     * @param routerId    limit to one router; null for all with at least one check
     */
    public List<RouterLanHealth> overview(String companyCode, Long routerId) {
        List<RouterLanHealth> routers = jdbcTemplate.query("""
                SELECT r.idxno, r.name, r.company_id, last.ok, last.error, good.checked_at,
                       r.radius_secret_fp, r.radius_secret_set_at, r.radius_secret_set_by,
                       good.hotspot_hosts, good.foreign_hosts, good.rogue_dhcp_servers,
                       good.radius_requests, good.radius_accepts, good.radius_rejects, good.radius_timeouts,
                       good.radius_bad_replies, good.radius_note,
                       good.clock_offset_seconds, good.ntp_status, good.clock_corrected,
                       fix.checked_at AS clock_corrected_at, fix.clock_offset_seconds AS clock_corrected_by,
                       ref.radius_requests AS ref_requests, ref.radius_accepts AS ref_accepts,
                       ref.radius_rejects AS ref_rejects, ref.radius_timeouts AS ref_timeouts,
                       ref.radius_bad_replies AS ref_bad_replies,
                       (good.checked_at IS NULL OR good.checked_at < now() - make_interval(mins => ?)) AS stale
                FROM network_routers r
                JOIN LATERAL (
                    SELECT s.ok, s.error FROM router_lan_scans s
                    WHERE s.router_idxno = r.idxno ORDER BY s.checked_at DESC LIMIT 1
                ) last ON TRUE
                LEFT JOIN LATERAL (
                    SELECT s.checked_at, s.hotspot_hosts, s.foreign_hosts, s.rogue_dhcp_servers,
                           s.radius_requests, s.radius_accepts, s.radius_rejects, s.radius_timeouts,
                           s.radius_bad_replies, s.radius_note, s.clock_offset_seconds, s.ntp_status, s.clock_corrected
                    FROM router_lan_scans s
                    WHERE s.router_idxno = r.idxno AND s.ok ORDER BY s.checked_at DESC LIMIT 1
                ) good ON TRUE
                LEFT JOIN LATERAL (
                    SELECT s.checked_at, s.clock_offset_seconds FROM router_lan_scans s
                    WHERE s.router_idxno = r.idxno AND s.clock_corrected AND s.checked_at >= now() - interval '7 days'
                    ORDER BY s.checked_at DESC LIMIT 1
                ) fix ON TRUE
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
                WHERE (CAST(? AS varchar) IS NULL OR lower(r.company_id) = lower(CAST(? AS varchar)))
                  AND (CAST(? AS bigint) IS NULL OR r.idxno = CAST(? AS bigint))
                  AND COALESCE(r.node_status, '') <> 'RETIRED'
                ORDER BY COALESCE(good.rogue_dhcp_servers, 0) DESC, COALESCE(good.foreign_hosts, 0) DESC, r.name
                """, (rs, i) -> {
            boolean ok = rs.getBoolean("ok");
            boolean stale = rs.getBoolean("stale");
            Integer foreign = (Integer) rs.getObject("foreign_hosts");
            Integer rogue = (Integer) rs.getObject("rogue_dhcp_servers");
            RadiusHealth.Verdict signIn = RadiusHealth.judge(
                    counters(rs, "radius_requests", "radius_accepts", "radius_rejects", "radius_timeouts", "radius_bad_replies"),
                    counters(rs, "ref_requests", "ref_accepts", "ref_rejects", "ref_timeouts", "ref_bad_replies"),
                    rs.getString("radius_note"));
            boolean signInBroken = signIn.status() == RadiusHealth.Status.NOT_WORKING
                    || signIn.status() == RadiusHealth.Status.NOT_SET_UP;
            com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker.Status password =
                    radiusSecretTracker.statusOf(rs.getString("radius_secret_fp"));
            boolean passwordOld = password == com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker.Status.OUT_OF_DATE;
            Integer clockOffset = (Integer) rs.getObject("clock_offset_seconds");
            String ntpStatus = rs.getString("ntp_status");
            String clock = clockStatus(clockOffset, rs.getBoolean("clock_corrected"), ntpStatus);
            // access points are counted below, by unit; ATTENTION for them is added there
            String status = stale ? "UNKNOWN"
                    : signInBroken || passwordOld || "WRONG".equals(clock) || (rogue != null && rogue > 0) || (foreign != null && foreign > 0)
                    ? "ATTENTION"
                    : "OK";
            String note = rs.getString("radius_note");
            return new RouterLanHealth(rs.getLong("idxno"), rs.getString("name"), rs.getString("company_id"), status,
                    instant(rs, "checked_at"), ok ? null : rs.getString("error"),
                    (Integer) rs.getObject("hotspot_hosts"), foreign, rogue,
                    0, 0, notSeenAfterMinutes,
                    signIn.status().name(), signIn.answered(), signIn.unanswered(),
                    RadiusHealth.NO_RADIUS_ENTRY.equals(note) ? null : note, signInWindowMinutes,
                    password.name(), instant(rs, "radius_secret_set_at"), rs.getString("radius_secret_set_by"),
                    clock, clockOffset, ntpStatus, instant(rs, "clock_corrected_at"),
                    (Integer) rs.getObject("clock_corrected_by"));
        }, staleAfterMinutes, signInWindowMinutes, companyCode, companyCode, routerId, routerId);

        java.util.Map<Long, List<AccessPoint>> units = new java.util.HashMap<>();
        for (AccessPoint unit : units(companyCode, routerId)) {
            units.computeIfAbsent(unit.routerId(), k -> new java.util.ArrayList<>()).add(unit);
        }
        return routers.stream().map(h -> {
            List<AccessPoint> mine = units.getOrDefault(h.routerId(), List.of());
            int seen = (int) mine.stream().filter(a -> "SEEN".equals(a.status())).count();
            int notSeen = (int) mine.stream().filter(a -> "NOT_SEEN".equals(a.status())).count();
            String status = "OK".equals(h.status()) && notSeen > 0 ? "ATTENTION" : h.status();
            return new RouterLanHealth(h.routerId(), h.routerName(), h.companyId(), status, h.checkedAt(), h.error(),
                    h.devicesOnHotspot(), h.devicesOnWrongAddress(), h.unauthorisedDhcpServers(), seen, notSeen,
                    h.notSeenAfterMinutes(), h.signInStatus(), h.signInAnswered(), h.signInUnanswered(),
                    h.signInNote(), h.signInWindowMinutes(), h.radiusPasswordStatus(), h.radiusPasswordSetAt(),
                    h.radiusPasswordSetBy(), h.clockStatus(), h.clockOffsetSeconds(), h.ntpStatus(),
                    h.clockCorrectedAt(), h.clockCorrectedBySeconds());
        }).toList();
    }

    /**
     * OK, WRONG, NO_TIME_SERVER or UNKNOWN (see {@link RouterLanHealth#clockStatus()}). A clock the
     * check has just set is no longer wrong; whether it stays right depends on the time server.
     */
    String clockStatus(Integer offsetSeconds, boolean corrected, String ntpStatus) {
        if (offsetSeconds == null) {
            return "UNKNOWN";
        }
        if (Math.abs((long) offsetSeconds) > clockToleranceSeconds && !corrected) {
            return "WRONG";
        }
        // an NTP client that could not be read says nothing against a clock that is right
        return ntpStatus == null || RouterClock.synchronised(ntpStatus) ? "OK" : "NO_TIME_SERVER";
    }

    /** One row per address, as stored; customers' own routers left out. */
    private record ApRow(long id, long routerId, String mac, String vendor, String label, boolean watched,
                         boolean silent, boolean dhcpNow, Instant dhcpSeenAt, String onInterface,
                         Instant firstSeen, Instant lastSeen) {
    }

    private List<ApRow> rows(String companyCode, Long routerId) {
        return jdbcTemplate.query("""
                SELECT a.*,
                       (a.last_seen_at < now() - make_interval(mins => ?)) AS silent,
                       COALESCE(a.dhcp_server_seen_at >= now() - make_interval(mins => ?), FALSE) AS dhcp_now
                FROM router_access_points a
                WHERE (CAST(? AS varchar) IS NULL OR lower(a.company_id) = lower(CAST(? AS varchar)))
                  AND (CAST(? AS bigint) IS NULL OR a.router_idxno = CAST(? AS bigint))
                  -- a customer's PPPoE router recorded by the CPE register is not one of our access points
                  AND NOT EXISTS (
                      SELECT 1 FROM network_routers c
                      WHERE c.router_role = 'CPE'
                        AND a.mac_address IN (upper(replace(COALESCE(c.cpe_mac_address, ''), '-', ':')),
                                              upper(replace(COALESCE(c.mac_address, ''), '-', ':'))))
                """, (rs, i) -> new ApRow(rs.getLong("id"), rs.getLong("router_idxno"), rs.getString("mac_address"),
                rs.getString("vendor"), rs.getString("label"), rs.getBoolean("watched"), rs.getBoolean("silent"),
                rs.getBoolean("dhcp_now"), instant(rs, "dhcp_server_seen_at"), rs.getString("on_interface"),
                instant(rs, "first_seen_at"), instant(rs, "last_seen_at")),
                notSeenAfterMinutes, dhcpFlagMinutes, companyCode, companyCode, routerId, routerId);
    }

    /** Access points as physical units: the addresses of one device grouped (see {@link AccessPointUnits}). */
    private List<AccessPoint> units(String companyCode, Long routerId) {
        java.util.Map<Long, List<ApRow>> byRouter = new java.util.LinkedHashMap<>();
        for (ApRow row : rows(companyCode, routerId)) {
            byRouter.computeIfAbsent(row.routerId(), k -> new java.util.ArrayList<>()).add(row);
        }
        List<AccessPoint> result = new java.util.ArrayList<>();
        byRouter.values().forEach(routerRows ->
                AccessPointUnits.group(routerRows, ApRow::mac).forEach(unit -> result.add(toUnit(unit))));
        return result;
    }

    private static AccessPoint toUnit(List<ApRow> unit) {
        // the address a person named, else the lowest: the one printed on the label
        ApRow main = unit.stream().filter(r -> r.label() != null).findFirst().orElse(unit.get(0));
        boolean watched = unit.stream().anyMatch(ApRow::watched);
        boolean seen = unit.stream().anyMatch(r -> !r.silent());
        String status = !watched ? "IGNORED" : seen ? "SEEN" : "NOT_SEEN";
        return new AccessPoint(main.id(), main.routerId(), main.mac(), main.vendor(), main.label(), watched, status,
                unit.stream().anyMatch(ApRow::dhcpNow),
                unit.stream().map(ApRow::dhcpSeenAt).filter(java.util.Objects::nonNull).max(Instant::compareTo).orElse(null),
                unit.stream().map(ApRow::onInterface).filter(java.util.Objects::nonNull).findFirst().orElse(null),
                unit.stream().map(ApRow::firstSeen).filter(java.util.Objects::nonNull).min(Instant::compareTo).orElse(null),
                unit.stream().map(ApRow::lastSeen).filter(java.util.Objects::nonNull).max(Instant::compareTo).orElse(null),
                unit.stream().map(ApRow::mac).filter(m -> !m.equals(main.mac())).toList());
    }

    /** Handing out addresses first, then watched ones, named before unnamed. */
    public List<AccessPoint> accessPoints(long routerId) {
        return units(null, routerId).stream()
                .sorted(java.util.Comparator.comparing((AccessPoint a) -> !a.actingAsDhcpServer())
                        .thenComparing(a -> !a.watched())
                        .thenComparing(a -> a.label() == null)
                        .thenComparing(AccessPoint::macAddress))
                .toList();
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
        long routerId = routerOf(accessPointId);
        // a name or watch change applies to every address of the same device
        List<List<ApRow>> units = AccessPointUnits.group(rows(null, routerId), ApRow::mac);
        List<ApRow> unit = units.stream().filter(u -> u.stream().anyMatch(r -> r.id() == accessPointId))
                .findFirst()
                .orElseThrow(() -> new ApiException("Access point not found", HttpStatus.NOT_FOUND));
        for (ApRow row : unit) {
            jdbcTemplate.update("""
                    UPDATE router_access_points
                    SET label = CASE WHEN ? THEN NULLIF(?, '') ELSE label END,
                        watched = COALESCE(?, watched),
                        updated_by = ?, updated_at = now()
                    WHERE id = ?
                    """, label != null, row.id() == accessPointId ? cleaned : null, watched, actor, row.id());
        }
        String mac = unit.stream().filter(r -> r.id() == accessPointId).findFirst().orElseThrow().mac();
        return units(null, routerId).stream()
                .filter(u -> u.macAddress().equals(mac) || u.otherMacAddresses().contains(mac))
                .findFirst()
                .orElseThrow(() -> new ApiException("Access point not found", HttpStatus.NOT_FOUND));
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
