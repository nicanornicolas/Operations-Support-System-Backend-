package com.ikonex.ibs_api.network.lanwatch;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Writes of the customer network watch. Called under the binding of the router's company. */
@Repository
@RequiredArgsConstructor
public class LanWatchStore {

    private final JdbcTemplate jdbcTemplate;

    /** Rogue DHCP servers counted by the previous successful check; null when there was none. */
    public Integer previousRogueCount(long routerIdxno) {
        List<Integer> rows = jdbcTemplate.query("""
                SELECT rogue_dhcp_servers FROM router_lan_scans
                WHERE router_idxno = ? AND ok ORDER BY checked_at DESC LIMIT 1
                """, (rs, i) -> (Integer) rs.getObject(1), routerIdxno);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Transactional
    public void recordScan(long routerIdxno, String companyCode, LanScanAnalyser.Result result,
                           RadiusHealth.Counters radius, String radiusNote, LanWatchScanner.ClockCheck clock) {
        LanWatchScanner.ClockCheck time = clock == null ? LanWatchScanner.ClockCheck.UNKNOWN : clock;
        for (LanScanAnalyser.SeenDevice device : result.accessPoints()) {
            jdbcTemplate.update("""
                    INSERT INTO router_access_points (company_id, router_idxno, mac_address, vendor, on_interface,
                                                      dhcp_server_seen_at)
                    VALUES (?, ?, ?, ?, ?, CASE WHEN ? THEN now() END)
                    ON CONFLICT (router_idxno, mac_address) DO UPDATE
                    SET last_seen_at = now(),
                        vendor = COALESCE(EXCLUDED.vendor, router_access_points.vendor),
                        on_interface = COALESCE(EXCLUDED.on_interface, router_access_points.on_interface),
                        dhcp_server_seen_at = COALESCE(EXCLUDED.dhcp_server_seen_at, router_access_points.dhcp_server_seen_at)
                    """, companyCode, routerIdxno, device.mac(), device.vendor(), device.onInterface(), device.dhcpServer());
        }
        // a device signed in to the hotspot is a customer (e.g. a Tenda in router mode), not one of
        // our access points; a person's own choice is left alone
        for (String mac : result.signedInMacs()) {
            if (result.rogueDhcpServers().contains(mac)) {
                continue;
            }
            jdbcTemplate.update("""
                    UPDATE router_access_points
                    SET watched = FALSE, updated_by = 'system: signed in to the hotspot as a customer', updated_at = now()
                    WHERE router_idxno = ? AND mac_address = ? AND watched AND updated_by IS NULL
                    """, routerIdxno, mac);
        }
        jdbcTemplate.update("""
                INSERT INTO router_lan_scans (company_id, router_idxno, ok, hotspot_hosts, foreign_hosts,
                                              rogue_dhcp_servers, access_points_seen,
                                              radius_requests, radius_accepts, radius_rejects, radius_timeouts,
                                              radius_bad_replies, radius_note,
                                              clock_offset_seconds, ntp_status, clock_corrected)
                VALUES (?, ?, TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, companyCode, routerIdxno, result.hotspotHosts(), result.foreignHosts(),
                result.rogueDhcpServers().size(), result.accessPoints().size(),
                radius == null ? null : radius.requests(), radius == null ? null : radius.accepts(),
                radius == null ? null : radius.rejects(), radius == null ? null : radius.timeouts(),
                radius == null ? null : radius.badReplies(),
                radiusNote == null ? null : radiusNote.substring(0, Math.min(radiusNote.length(), 160)),
                time.offsetSeconds(), time.ntpStatus(), time.corrected() ? Boolean.TRUE : null);
    }

    public void recordFailure(long routerIdxno, String companyCode, String error) {
        jdbcTemplate.update("""
                INSERT INTO router_lan_scans (company_id, router_idxno, ok, error) VALUES (?, ?, FALSE, ?)
                """, companyCode, routerIdxno, error == null ? null : error.substring(0, Math.min(error.length(), 300)));
    }

    public int prune(long routerIdxno, int keepDays) {
        return jdbcTemplate.update(
                "DELETE FROM router_lan_scans WHERE router_idxno = ? AND checked_at < now() - make_interval(days => ?)",
                routerIdxno, keepDays);
    }
}
