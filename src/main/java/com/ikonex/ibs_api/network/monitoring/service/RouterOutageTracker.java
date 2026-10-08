package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the 30-second router health checks into outage records in network_outages.
 * <ul>
 *   <li>Opens an outage when a router fails {@code outage.detection.open-after-failed-checks}
 *       checks in a row (default 4, about 2 minutes).</li>
 *   <li>Closes it when the router answers {@code outage.detection.close-after-good-checks}
 *       checks in a row (default 2, about 1 minute).</li>
 *   <li>After recovery, reads the router's uptime to tell a power cut (uptime restarted)
 *       from a lost connection (router stayed on).</li>
 * </ul>
 * It only records. Nothing is paused, credited or sent from here.
 * <p>
 * Everything it needs is in the database (the snapshots and the open outage row), so a
 * backend restart in the middle of an outage loses nothing.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RouterOutageTracker {

    public enum Observation {
        /** No API answer and no reply to any reachability probe. */
        DOWN,
        /** API answered; the router's uptime is known. */
        UP,
        /** Replies to probes but the API call failed (busy, wrong password): on, uptime unknown. */
        RESPONDING
    }

    /** Failed checks further apart than this are not "in a row": the job itself was not running. */
    private static final Duration MAX_GAP = Duration.ofSeconds(150);

    private static final Pattern UPTIME_UNIT = Pattern.compile("(\\d+)([wdhms])");
    private static final Pattern UPTIME_CLOCK = Pattern.compile("(\\d{1,2}):(\\d{2}):(\\d{2})");

    private final JdbcTemplate jdbcTemplate;

    /** When each router last answered anything; a RESPONDING check leaves no snapshot row. */
    private final Map<Long, Instant> lastAnswered = new ConcurrentHashMap<>();

    @Value("${outage.detection.enabled:${OUTAGE_DETECTION_ENABLED:true}}")
    private boolean enabled;

    @Value("${outage.detection.open-after-failed-checks:4}")
    private int openAfter;

    @Value("${outage.detection.close-after-good-checks:2}")
    private int closeAfter;

    private record OpenOutage(UUID id, int recoveryProbes) {
    }

    /**
     * Called once per health check, after the check's snapshot (if any) is saved.
     * Never throws: a fault here must not stop telemetry collection.
     */
    public void observe(NetworkRouter router, Observation observation, String uptime) {
        if (!enabled || router == null || router.getIdxno() == null) {
            return;
        }
        try {
            apply(router, observation, uptime);
        } catch (RuntimeException ex) {
            log.warn("[OUTAGE] could not record {} for router {}: {}", observation, router.getName(), ex.getMessage());
        }
    }

    private void apply(NetworkRouter router, Observation observation, String uptime) {
        Long routerId = router.getIdxno();
        OpenOutage open = findOpen(routerId);

        if (observation == Observation.DOWN) {
            if (open == null) {
                openIfDownLongEnough(router);
            } else if (open.recoveryProbes() > 0) {
                // it answered and went away again: recovery starts over
                jdbcTemplate.update("""
                        UPDATE network_outages SET recovery_probes = 0, recovery_started_at = NULL
                        WHERE id = ? AND status = 'IN_PROGRESS'
                        """, open.id());
            }
            return;
        }

        lastAnswered.put(routerId, Instant.now());
        Long uptimeSeconds = observation == Observation.UP ? parseUptimeSeconds(uptime) : null;

        if (open != null) {
            int probes = open.recoveryProbes() + 1;
            if (probes < closeAfter) {
                jdbcTemplate.update("""
                        UPDATE network_outages
                        SET recovery_probes = ?, recovery_started_at = COALESCE(recovery_started_at, now())
                        WHERE id = ? AND status = 'IN_PROGRESS'
                        """, probes, open.id());
                return;
            }
            // The outage ended at the first good check of the run, not at the one that confirms it.
            int closed = jdbcTemplate.update("""
                    UPDATE network_outages
                    SET status = 'RESOLVED', recovery_probes = ?,
                        resolved_at = (COALESCE(recovery_started_at, now()) AT TIME ZONE 'Africa/Nairobi'),
                        updated_at = (now() AT TIME ZONE 'Africa/Nairobi')
                    WHERE id = ? AND status = 'IN_PROGRESS'
                    """, probes, open.id());
            if (closed > 0) {
                log.warn("[OUTAGE] CLOSED router={} ({}) company={} outage={}",
                        router.getName(), routerId, router.getCompanyId(), open.id());
            }
        }

        if (uptimeSeconds != null) {
            classifyRecovered(routerId, uptimeSeconds);
        }
    }

    private OpenOutage findOpen(Long routerId) {
        List<OpenOutage> rows = jdbcTemplate.query("""
                SELECT id, recovery_probes FROM network_outages
                WHERE router_idxno = ? AND status = 'IN_PROGRESS'
                ORDER BY started_at DESC LIMIT 1
                """, (rs, i) -> new OpenOutage(rs.getObject("id", UUID.class), rs.getInt("recovery_probes")), routerId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void openIfDownLongEnough(NetworkRouter router) {
        Long routerId = router.getIdxno();
        record Check(boolean reachable, Instant at) {
        }
        List<Check> latest = jdbcTemplate.query("""
                SELECT reachable, created_at FROM router_health_snapshots
                WHERE router_id = ? ORDER BY created_at DESC LIMIT ?
                """, (rs, i) -> new Check(rs.getBoolean("reachable"), rs.getTimestamp("created_at").toInstant()),
                routerId, openAfter);
        if (latest.size() < openAfter) {
            return;
        }
        Instant newer = Instant.now();
        for (Check check : latest) {
            if (check.reachable() || Duration.between(check.at(), newer).compareTo(MAX_GAP) > 0) {
                return;
            }
            newer = check.at();
        }
        Instant answered = lastAnswered.get(routerId);
        if (answered != null && answered.isAfter(latest.get(latest.size() - 1).at())) {
            return;
        }
        // Closed by a person (retired router, false alarm): stays closed until the router
        // has answered at least once since.
        List<Timestamp> heldClosedAt = jdbcTemplate.queryForList("""
                SELECT (o.resolved_at AT TIME ZONE 'Africa/Nairobi') FROM network_outages o
                WHERE o.router_idxno = ? AND o.closed_by IS NOT NULL
                  AND o.resolved_at = (SELECT max(resolved_at) FROM network_outages WHERE router_idxno = ?)
                  AND NOT EXISTS (SELECT 1 FROM router_health_snapshots s
                                  WHERE s.router_id = o.router_idxno AND s.reachable
                                    AND s.created_at > (o.resolved_at AT TIME ZONE 'Africa/Nairobi'))
                """, Timestamp.class, routerId, routerId);
        if (!heldClosedAt.isEmpty() && heldClosedAt.get(0) != null
                && (answered == null || !answered.isAfter(heldClosedAt.get(0).toInstant()))) {
            return;
        }

        // Start of the outage: the first failed check since the router last answered (looking
        // back a day at most, and never into an earlier outage).
        Map<String, Object> run = jdbcTemplate.queryForMap("""
                WITH last_up AS (
                    SELECT max(created_at) AS at FROM router_health_snapshots
                    WHERE router_id = ? AND reachable
                ), last_outage AS (
                    SELECT max(resolved_at AT TIME ZONE 'Africa/Nairobi') AS at FROM network_outages
                    WHERE router_idxno = ? AND resolved_at IS NOT NULL
                )
                SELECT (SELECT at FROM last_up) AS last_up_at,
                       (SELECT min(s.created_at) FROM router_health_snapshots s
                        WHERE s.router_id = ? AND NOT s.reachable
                          AND s.created_at > now() - interval '24 hours'
                          AND s.created_at > COALESCE((SELECT at FROM last_up), '-infinity')
                          AND s.created_at > COALESCE((SELECT at FROM last_outage), '-infinity')) AS started_at
                """, routerId, routerId, routerId);
        Timestamp startedAt = (Timestamp) run.get("started_at");
        if (startedAt == null) {
            startedAt = Timestamp.from(latest.get(latest.size() - 1).at());
        }
        String station = router.getStationIdxno() != null ? String.valueOf(router.getStationIdxno()) : null;

        int opened = jdbcTemplate.update("""
                INSERT INTO network_outages (router_idxno, station_id, company_id, status, detected_by,
                                             started_at, last_seen_up_at, reason, created_at, updated_at)
                VALUES (?, ?, ?, 'IN_PROGRESS', 'PROBE',
                        (CAST(? AS timestamptz) AT TIME ZONE 'Africa/Nairobi'), CAST(? AS timestamptz), ?,
                        (now() AT TIME ZONE 'Africa/Nairobi'), (now() AT TIME ZONE 'Africa/Nairobi'))
                ON CONFLICT (router_idxno) WHERE status = 'IN_PROGRESS' DO NOTHING
                """, routerId, station, router.getCompanyId(), startedAt, run.get("last_up_at"),
                "Router stopped answering health checks (" + openAfter + " in a row)");
        if (opened > 0) {
            log.warn("[OUTAGE] OPENED router={} ({}) company={} station={} since={}",
                    router.getName(), routerId, router.getCompanyId(), station, startedAt.toInstant());
        }
    }

    /**
     * Fills in why a recovered outage happened, once the router's uptime can be read.
     * The router started up at (now - uptime). If that is after the last time it was seen
     * working, it lost power or was restarted; if before, it stayed on and only the
     * connection to it was lost.
     */
    private void classifyRecovered(Long routerId, long uptimeSeconds) {
        jdbcTemplate.update("""
                UPDATE network_outages o
                SET router_booted_at = b.booted_at,
                    router_restarted = b.booted_at > b.reference_at,
                    cause = CASE WHEN b.booted_at > b.reference_at THEN 'POWER_LOSS' ELSE 'LINK_LOSS' END,
                    updated_at = (now() AT TIME ZONE 'Africa/Nairobi')
                FROM (
                    SELECT id, now() - make_interval(secs => ?) AS booted_at,
                           COALESCE(last_seen_up_at, started_at AT TIME ZONE 'Africa/Nairobi') AS reference_at
                    FROM network_outages
                    WHERE router_idxno = ? AND status = 'RESOLVED' AND detected_by = 'PROBE'
                      AND router_restarted IS NULL
                      AND resolved_at > (now() AT TIME ZONE 'Africa/Nairobi') - interval '24 hours'
                ) b
                WHERE o.id = b.id
                """, uptimeSeconds, routerId);
    }

    /** RouterOS uptime: "1w2d3h4m5s" from the API, "1w2d03:04:05" from the terminal. Null when unreadable. */
    static Long parseUptimeSeconds(String uptime) {
        if (uptime == null || uptime.isBlank()) {
            return null;
        }
        String text = uptime.trim().toLowerCase();
        long seconds = 0;
        boolean found = false;
        Matcher clock = UPTIME_CLOCK.matcher(text);
        if (clock.find()) {
            seconds += Long.parseLong(clock.group(1)) * 3600 + Long.parseLong(clock.group(2)) * 60
                    + Long.parseLong(clock.group(3));
            text = text.substring(0, clock.start());
            found = true;
        }
        Matcher unit = UPTIME_UNIT.matcher(text);
        while (unit.find()) {
            long value = Long.parseLong(unit.group(1));
            seconds += switch (unit.group(2)) {
                case "w" -> value * 604_800;
                case "d" -> value * 86_400;
                case "h" -> value * 3_600;
                case "m" -> value * 60;
                default -> value;
            };
            found = true;
        }
        return found ? seconds : null;
    }
}
