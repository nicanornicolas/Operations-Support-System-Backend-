package com.ikonex.ibs_api.network.monitoring.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * History read from router_health_snapshots (one row per collection, every 30 s by default;
 * a row with reachable = false marks a collection the router did not answer).
 * <p>
 * Outage rows exist only from the release that introduced them, and a period in which this
 * application itself was not collecting has no rows at all: it is reported as NO_DATA, never
 * as up or down.
 */
@Service
@RequiredArgsConstructor
public class RouterHealthHistoryService {

    /** Incidents listed in full; the count and downtime still cover all of them. */
    private static final int INCIDENT_LIMIT = 30;

    private final JdbcTemplate jdbcTemplate;

    public Map<String, Object> series(Long routerId, String range) {
        Window window = Window.of(range);
        List<Map<String, Object>> points = jdbcTemplate.query("""
                SELECT to_timestamp(floor(extract(epoch FROM created_at) / ?) * ?) AS bucket,
                       round(avg(cpu_usage) FILTER (WHERE reachable))::int AS cpu,
                       round(avg(100 - free_memory * 100.0 / NULLIF(total_memory, 0)) FILTER (WHERE reachable))::int AS memory,
                       round(avg(100 - free_disk * 100.0 / NULLIF(total_disk, 0)) FILTER (WHERE reachable))::int AS disk,
                       round(avg(latency_ms) FILTER (WHERE reachable AND latency_ms > 0))::int AS latency,
                       round(avg(packet_loss_pct))::int AS loss,
                       round(avg(wan_rx_bps) FILTER (WHERE reachable))::bigint AS rx,
                       round(avg(wan_tx_bps) FILTER (WHERE reachable))::bigint AS tx,
                       round(avg(active_pppoe_sessions) FILTER (WHERE reachable))::int AS pppoe,
                       round(avg(active_hotspot_sessions) FILTER (WHERE reachable))::int AS hotspot
                FROM router_health_snapshots
                WHERE router_id = ? AND created_at >= now() - make_interval(hours => ?)
                GROUP BY 1
                ORDER BY 1
                """, (rs, i) -> {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("at", rs.getTimestamp("bucket").toInstant());
            point.put("cpuPct", rs.getObject("cpu"));
            point.put("memoryPct", rs.getObject("memory"));
            point.put("diskPct", rs.getObject("disk"));
            point.put("latencyMs", rs.getObject("latency"));
            point.put("packetLossPct", rs.getObject("loss"));
            point.put("wanRxBps", rs.getObject("rx"));
            point.put("wanTxBps", rs.getObject("tx"));
            point.put("pppoeSessions", rs.getObject("pppoe"));
            point.put("hotspotSessions", rs.getObject("hotspot"));
            return point;
        }, window.bucketSeconds(), window.bucketSeconds(), routerId, window.hours());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("range", window.label());
        result.put("bucketSeconds", window.bucketSeconds());
        result.put("points", points);
        return result;
    }

    public Map<String, Object> reachability(Long routerId, int days) {
        int span = Math.max(1, Math.min(days, 30));

        List<Map<String, Object>> hours = jdbcTemplate.query("""
                SELECT date_trunc('hour', created_at) AS hour,
                       count(*) AS total,
                       count(*) FILTER (WHERE NOT reachable) AS down
                FROM router_health_snapshots
                WHERE router_id = ? AND created_at >= now() - make_interval(days => ?)
                GROUP BY 1
                ORDER BY 1
                """, (rs, i) -> {
            long total = rs.getLong("total");
            long down = rs.getLong("down");
            Map<String, Object> hour = new LinkedHashMap<>();
            hour.put("at", rs.getTimestamp("hour").toInstant());
            hour.put("status", down == 0 ? "UP" : down == total ? "DOWN" : "PARTIAL");
            return hour;
        }, routerId, span);

        Map<String, Object> totals = jdbcTemplate.queryForMap("""
                SELECT count(*) AS total, count(*) FILTER (WHERE NOT reachable) AS down
                FROM router_health_snapshots
                WHERE router_id = ? AND created_at >= now() - make_interval(days => ?)
                """, routerId, span);
        long total = ((Number) totals.get("total")).longValue();
        long down = ((Number) totals.get("down")).longValue();

        // Gaps and islands: each run of consecutive outage rows is one incident.
        List<Map<String, Object>> incidents = new ArrayList<>();
        long downtimeSeconds = 0;
        List<Map<String, Object>> runs = jdbcTemplate.queryForList("""
                WITH s AS (
                    SELECT created_at, reachable,
                           row_number() OVER (ORDER BY created_at)
                             - row_number() OVER (PARTITION BY reachable ORDER BY created_at) AS run,
                           lead(created_at) OVER (ORDER BY created_at) AS next_at
                    FROM router_health_snapshots
                    WHERE router_id = ? AND created_at >= now() - make_interval(days => ?)
                )
                SELECT min(created_at) AS started_at,
                       max(next_at) AS recovered_at,
                       max(created_at) AS last_down_at
                FROM s
                WHERE NOT reachable
                GROUP BY run
                ORDER BY started_at DESC
                """, routerId, span);
        for (Map<String, Object> run : runs) {
            Timestamp started = (Timestamp) run.get("started_at");
            Timestamp recovered = (Timestamp) run.get("recovered_at");
            Timestamp lastDown = (Timestamp) run.get("last_down_at");
            // no later row at all: the router is still down
            boolean ongoing = recovered == null || !recovered.after(lastDown);
            long end = ongoing ? System.currentTimeMillis() : recovered.getTime();
            long seconds = Math.max(0, (end - started.getTime()) / 1000);
            downtimeSeconds += seconds;
            if (incidents.size() < INCIDENT_LIMIT) {
                Map<String, Object> incident = new LinkedHashMap<>();
                incident.put("startedAt", started.toInstant());
                incident.put("recoveredAt", ongoing ? null : recovered.toInstant());
                incident.put("durationSeconds", seconds);
                incident.put("ongoing", ongoing);
                incidents.add(incident);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("days", span);
        result.put("uptimePct", total == 0 ? null : Math.round((total - down) * 10000.0 / total) / 100.0);
        result.put("incidentCount", runs.size());
        result.put("downtimeSeconds", downtimeSeconds);
        result.put("hours", hours);
        result.put("incidents", incidents);
        return result;
    }

    record Window(String label, int hours, int bucketSeconds) {
        static Window of(String range) {
            return switch (range == null ? "" : range.trim().toLowerCase()) {
                case "1h" -> new Window("1h", 1, 60);
                case "7d" -> new Window("7d", 168, 3600);
                case "30d", "1m" -> new Window("30d", 720, 6 * 3600);
                default -> new Window("24h", 24, 600);
            };
        }
    }
}
