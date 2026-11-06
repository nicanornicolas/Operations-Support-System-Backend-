package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.radius.RadacctByteMath;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Figures for the router operations page: who uses the router, what it earned this month,
 * how available it was and a health score, all read from the database (no router call).
 * Status and online users follow the same sources as the routers list and the live
 * sessions page, so the screens agree.
 * <p>
 * Revenue is keyed on {@code network_device.id} (account_postings.router_id holds the device
 * id at every write site); telemetry is keyed on {@code network_routers.idxno}. Both ids are
 * resolved here so callers only pass the router.
 */
@Service
@RequiredArgsConstructor
public class RouterOverviewService {

    static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");
    /** 4700 is the platform's own system fee income: never part of a company's, or all companies', revenue. */
    private static final String REVENUE_CODE = "((ap.account_code LIKE '4%' AND ap.account_code <> '4700') OR ap.account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))";
    /** A router whose last reading is older than this is reported offline. */
    private static final Duration FRESH = Duration.ofMinutes(3);
    /** Accounting rows are deleted 90 days after they end, so "registered" cannot reach further back. */
    private static final int REGISTERED_DAYS = 90;
    private static final int PAYMENTS_LIMIT = 100;

    private final JdbcTemplate jdbcTemplate;
    private final LiveSessionRepository liveSessionRepository;

    public Map<String, Object> overview(NetworkRouter router) {
        Map<String, Object> device = device(router.getIdxno());
        Long deviceId = device == null ? null : ((Number) device.get("id")).longValue();
        List<String> nasIps = nasIps(router, device);

        LocalDate today = LocalDate.now(NAIROBI);
        Timestamp monthStart = Timestamp.valueOf(today.withDayOfMonth(1).atStartOfDay());

        Map<String, Object> latest = latestSnapshot(router.getIdxno());
        Map<String, Object> latestReading = latestReading(router.getIdxno());
        Map<String, Object> lastHour = jdbcTemplate.queryForMap("""
                SELECT round(avg(latency_ms) FILTER (WHERE reachable AND latency_ms > 0))::int AS latency,
                       round(avg(packet_loss_pct))::int AS loss
                FROM router_health_snapshots
                WHERE router_id = ? AND created_at >= now() - interval '1 hour'
                """, router.getIdxno());
        Double uptime24h = uptimePct(router.getIdxno(), 1);
        Double uptime30d = uptimePct(router.getIdxno(), 30);

        boolean answered = latest != null && Boolean.TRUE.equals(latest.get("reachable"));
        boolean fresh = latest != null
                && ((Timestamp) latest.get("created_at")).toInstant().isAfter(Instant.now().minus(FRESH));
        // Two checks watch a router: the telemetry reading (taken with the router's API login)
        // and the device health check the routers list shows. A recent reading decides; with
        // none, the health check does, so this page and the list never disagree.
        boolean healthCheckOnline = device != null && Boolean.TRUE.equals(device.get("online"));
        boolean online = fresh ? answered : healthCheckOnline;
        String statusSource = fresh ? "TELEMETRY" : device != null ? "HEALTH_CHECK" : "NONE";
        // why there is no recent reading, in the operator's terms; null when there is one
        String telemetryNote = fresh ? null : telemetryNote(router, latest);
        // a score needs readings: without a recent one the router is either down (0) or unscored
        String offlineReason = online ? null : latest == null ? "no readings yet"
                : !fresh ? "no reading in the last " + FRESH.toMinutes() + " minutes" : "not answering";
        boolean scored = fresh || !online;

        Map<String, Object> routerInfo = new LinkedHashMap<>();
        routerInfo.put("routerId", router.getIdxno());
        routerInfo.put("deviceId", deviceId);
        routerInfo.put("name", router.getName());
        routerInfo.put("model", router.getModel());
        routerInfo.put("routerOsVersion", latestReading == null ? router.getFirmwareVersion() : latestReading.get("routeros_version"));
        routerInfo.put("ipAddress", router.getIpAddress());
        routerInfo.put("vpnIp", router.getVpnIp());
        routerInfo.put("uptime", latestReading == null ? router.getUptime() : latestReading.get("uptime"));
        routerInfo.put("online", online);
        routerInfo.put("statusSource", statusSource);
        routerInfo.put("telemetryNote", telemetryNote);
        // lastSeenAt is the latest check, answered or not; readingAt is when the uptime, version and
        // CPU/memory/disk figures were read (the last check the router answered), which can be hours older
        routerInfo.put("lastSeenAt", latest == null ? null : ((Timestamp) latest.get("created_at")).toInstant());
        routerInfo.put("readingAt", latestReading == null ? null : ((Timestamp) latestReading.get("created_at")).toInstant());
        routerInfo.put("companyId", router.getCompanyId());
        routerInfo.put("stationName", device == null ? null : device.get("station_name"));
        routerInfo.put("hotspotEnabled", device == null ? null : device.get("hotspot_enabled"));
        routerInfo.put("pppoeEnabled", device == null ? null : device.get("pppoe_enabled"));

        Map<String, Object> figures = new LinkedHashMap<>();
        // Online now, as the dashboard and the live sessions page count it. The router's own
        // count is used only when it is recent and higher: a count that cannot be read is stored as 0.
        LiveSessionRepository.RouterOnline counted = deviceId == null ? null
                : liveSessionRepository.onlineByRouter(router.getCompanyId()).get(deviceId);
        long pppoe = counted == null ? 0 : counted.pppoe();
        long hotspot = counted == null ? 0 : counted.hotspot();
        long users = counted == null ? 0 : counted.total();
        if (fresh && latestReading != null) {
            long reportedPppoe = number(latestReading.get("active_pppoe_sessions"));
            long reportedHotspot = number(latestReading.get("active_hotspot_sessions"));
            if (reportedPppoe + reportedHotspot > users) {
                pppoe = reportedPppoe;
                hotspot = reportedHotspot;
                users = reportedPppoe + reportedHotspot;
            }
        }
        figures.put("activePppoe", deviceId == null ? null : pppoe);
        figures.put("activeHotspot", deviceId == null ? null : hotspot);
        figures.put("activeUsers", deviceId == null ? null : users);
        figures.put("registeredUsers", registeredUsers(nasIps));
        figures.put("registeredUsersDays", REGISTERED_DAYS);
        figures.put("dataThisMonthBytes", bytesSince(nasIps, monthStart));
        figures.put("revenueThisMonth", revenueSince(deviceId, monthStart));
        figures.put("revenueDaily", revenueDaily(deviceId, monthStart));
        figures.put("uptime30dPct", uptime30d);
        figures.put("currency", "KES");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("router", routerInfo);
        result.put("figures", figures);
        result.put("health", !scored ? unscored(uptime24h) : health(offlineReason, uptime24h,
                latestReading == null ? null : (Integer) latestReading.get("cpu_usage"),
                latestReading == null ? null : usedPct(latestReading.get("free_memory"), latestReading.get("total_memory")),
                latestReading == null ? null : usedPct(latestReading.get("free_disk"), latestReading.get("total_disk")),
                (Integer) lastHour.get("latency"), (Integer) lastHour.get("loss")));
        return result;
    }

    /** Revenue postings attributed to this router's device, newest first. */
    public List<Map<String, Object>> payments(NetworkRouter router, int days) {
        Map<String, Object> device = device(router.getIdxno());
        if (device == null) {
            return List.of();
        }
        int span = Math.max(1, Math.min(days, 90));
        return jdbcTemplate.query("""
                SELECT ap.occurred_at, -ap.amount AS amount, ap.service_type, ap.memo, ap.customer_id,
                       ap.package_id
                FROM account_postings ap
                WHERE %s AND ap.router_id = ?
                  AND ap.occurred_at >= LOCALTIMESTAMP - make_interval(days => ?)
                ORDER BY ap.occurred_at DESC
                LIMIT ?
                """.formatted(REVENUE_CODE), (rs, i) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("occurredAt", rs.getTimestamp("occurred_at").toLocalDateTime());
            row.put("amount", money(rs.getBigDecimal("amount")));
            row.put("serviceType", rs.getString("service_type"));
            row.put("memo", rs.getString("memo"));
            row.put("customerId", rs.getObject("customer_id"));
            row.put("packageId", rs.getObject("package_id"));
            return row;
        }, ((Number) device.get("id")).longValue(), span, PAYMENTS_LIMIT);
    }

    /**
     * Health out of 100. A router that is not answering, or has no recent reading
     * ({@code offlineReason} set), scores 0; otherwise each reading
     * outside its comfortable range takes points off, and every deduction is listed so the
     * page can say why the score is what it is. Bands: 80+ good, 50-79 fair, below 50 poor.
     */
    static Map<String, Object> health(String offlineReason, Double uptime24hPct, Integer cpuPct, Integer memoryPct,
                                      Integer diskPct, Integer latencyMs, Integer lossPct) {
        List<Map<String, Object>> deductions = new ArrayList<>();
        int score;
        if (offlineReason != null) {
            score = 0;
            deductions.add(deduction("Reachability", offlineReason, 100));
        } else {
            int total = 0;
            if (uptime24hPct != null && uptime24hPct < 100) {
                int points = (int) Math.min(40, Math.round((100 - uptime24hPct) * 2));
                total += add(deductions, "Uptime (24 h)", uptime24hPct + "%", points);
            }
            if (cpuPct != null) {
                total += add(deductions, "CPU", cpuPct + "%", cpuPct > 80 ? 20 : cpuPct > 60 ? 10 : 0);
            }
            if (memoryPct != null) {
                total += add(deductions, "Memory", memoryPct + "%", memoryPct > 90 ? 15 : memoryPct > 80 ? 8 : 0);
            }
            if (diskPct != null) {
                total += add(deductions, "Disk", diskPct + "%", diskPct > 90 ? 10 : diskPct > 80 ? 5 : 0);
            }
            if (latencyMs != null) {
                total += add(deductions, "Latency (1 h)", latencyMs + " ms", latencyMs > 300 ? 10 : latencyMs > 150 ? 5 : 0);
            }
            if (lossPct != null) {
                total += add(deductions, "Packet loss (1 h)", lossPct + "%", lossPct > 10 ? 15 : lossPct > 2 ? 5 : 0);
            }
            score = Math.max(0, 100 - total);
        }
        Map<String, Object> health = new LinkedHashMap<>();
        health.put("score", score);
        health.put("band", score >= 80 ? "GOOD" : score >= 50 ? "FAIR" : "POOR");
        health.put("cpuPct", cpuPct);
        health.put("memoryPct", memoryPct);
        health.put("diskPct", diskPct);
        health.put("latencyMs", latencyMs);
        health.put("packetLossPct", lossPct);
        health.put("uptime24hPct", uptime24hPct);
        health.put("deductions", deductions);
        return health;
    }

    /** Online by the health check but with no recent reading: there is nothing to score. */
    static Map<String, Object> unscored(Double uptime24hPct) {
        Map<String, Object> health = new LinkedHashMap<>();
        health.put("score", null);
        health.put("band", "UNKNOWN");
        health.put("cpuPct", null);
        health.put("memoryPct", null);
        health.put("diskPct", null);
        health.put("latencyMs", null);
        health.put("packetLossPct", null);
        health.put("uptime24hPct", uptime24hPct);
        health.put("deductions", List.of());
        return health;
    }

    /**
     * Why no reading was taken in the last few minutes. Readings are collected only for
     * routers with a stored API login whose login has been confirmed (AUTHENTICATED).
     */
    static String telemetryNote(NetworkRouter router, Map<String, Object> latest) {
        boolean hasLogin = router.getRouterPassword() != null && !router.getRouterPassword().isBlank();
        if (!hasLogin) {
            return "No readings are collected: this router has no API login stored. Reprovision it to store one.";
        }
        if (!"AUTHENTICATED".equalsIgnoreCase(router.getAuthenticationStatus())) {
            return "No readings are collected: this router's API login has not been confirmed (status "
                    + (router.getAuthenticationStatus() == null ? "not set" : router.getAuthenticationStatus())
                    + "). Run Diagnose: a successful login confirms it and readings start within a few minutes.";
        }
        return latest == null
                ? "No reading has been taken yet. The router's API may be refusing the stored login."
                : "No reading in the last " + FRESH.toMinutes() + " minutes. The router's API may be refusing the stored login.";
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }

    private static int add(List<Map<String, Object>> deductions, String reading, String value, int points) {
        if (points > 0) {
            deductions.add(deduction(reading, value, points));
        }
        return points;
    }

    private static Map<String, Object> deduction(String reading, String value, int points) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("reading", reading);
        d.put("value", value);
        d.put("points", points);
        return d;
    }

    /** {@code network_device.id} of this router, or null when it has no device row. */
    public Long deviceId(Long routerIdxno) {
        Map<String, Object> device = device(routerIdxno);
        return device == null ? null : ((Number) device.get("id")).longValue();
    }

    /** The device row of this router; the most recently created one if several point at it. */
    private Map<String, Object> device(Long routerIdxno) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT nd.id, nd.ip_address, nd.vpn_ip, nd.hotspot_enabled, nd.pppoe_enabled, nd.online,
                       s.name AS station_name
                FROM network_device nd
                LEFT JOIN stations s ON s.idxno::text = nd.station_id
                WHERE nd.router_id = ?
                ORDER BY nd.active DESC NULLS LAST, nd.created_at DESC NULLS LAST, nd.id DESC
                LIMIT 1
                """, routerIdxno);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Addresses the router reports to RADIUS from: its tunnel address, and its own address on older rows. */
    private static List<String> nasIps(NetworkRouter router, Map<String, Object> device) {
        List<String> ips = new ArrayList<>();
        for (Object candidate : new Object[]{router.getVpnIp(), router.getIpAddress(),
                device == null ? null : device.get("vpn_ip"), device == null ? null : device.get("ip_address")}) {
            if (candidate == null) continue;
            String ip = candidate.toString().trim();
            int slash = ip.indexOf('/');
            if (slash > 0) ip = ip.substring(0, slash);
            if (!ip.isBlank() && !ips.contains(ip)) ips.add(ip);
        }
        return ips;
    }

    private Map<String, Object> latestSnapshot(Long routerIdxno) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT reachable, created_at FROM router_health_snapshots
                WHERE router_id = ? ORDER BY created_at DESC LIMIT 1
                """, routerIdxno);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Map<String, Object> latestReading(Long routerIdxno) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT cpu_usage, total_memory, free_memory, total_disk, free_disk, uptime, routeros_version,
                       active_pppoe_sessions, active_hotspot_sessions, created_at
                FROM router_health_snapshots
                WHERE router_id = ? AND reachable ORDER BY created_at DESC LIMIT 1
                """, routerIdxno);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Double uptimePct(Long routerIdxno, int days) {
        Map<String, Object> totals = jdbcTemplate.queryForMap("""
                SELECT count(*) AS total, count(*) FILTER (WHERE NOT reachable) AS down
                FROM router_health_snapshots
                WHERE router_id = ? AND created_at >= now() - make_interval(days => ?)
                """, routerIdxno, days);
        long total = ((Number) totals.get("total")).longValue();
        long down = ((Number) totals.get("down")).longValue();
        return total == 0 ? null : Math.round((total - down) * 10000.0 / total) / 100.0;
    }

    private Long registeredUsers(List<String> nasIps) {
        if (nasIps.isEmpty()) return 0L;
        return jdbcTemplate.queryForObject("""
                SELECT count(DISTINCT lower(username))
                FROM radacct
                WHERE split_part(CAST(nasipaddress AS varchar), '/', 1) = ANY (?)
                  AND acctstarttime >= LOCALTIMESTAMP - make_interval(days => ?)
                """, Long.class, nasIps.toArray(String[]::new), REGISTERED_DAYS);
    }

    /** Upload + download of sessions that started since {@code from}, counted in full. */
    private Long bytesSince(List<String> nasIps, Timestamp from) {
        if (nasIps.isEmpty()) return 0L;
        BigDecimal bytes = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(%s), 0)
                FROM radacct
                WHERE split_part(CAST(nasipaddress AS varchar), '/', 1) = ANY (?)
                  AND acctstarttime >= ?
                """.formatted(RadacctByteMath.GRAND_TOTAL_PG), BigDecimal.class, nasIps.toArray(String[]::new), from);
        return bytes == null ? 0L : bytes.longValue();
    }

    private BigDecimal revenueSince(Long deviceId, Timestamp from) {
        if (deviceId == null) return money(null);
        return money(jdbcTemplate.queryForObject("""
                SELECT -SUM(ap.amount) FROM account_postings ap
                WHERE %s AND ap.router_id = ? AND ap.occurred_at >= ?
                """.formatted(REVENUE_CODE), BigDecimal.class, deviceId, from));
    }

    private List<Map<String, Object>> revenueDaily(Long deviceId, Timestamp from) {
        if (deviceId == null) return List.of();
        return jdbcTemplate.query("""
                SELECT d::date AS day, COALESCE(-SUM(ap.amount), 0) AS amount
                FROM generate_series(CAST(? AS timestamp), date_trunc('day', LOCALTIMESTAMP), interval '1 day') d
                LEFT JOIN account_postings ap
                       ON %s AND ap.router_id = ?
                      AND ap.occurred_at >= d AND ap.occurred_at < d + interval '1 day'
                GROUP BY d
                ORDER BY d
                """.formatted(REVENUE_CODE), (rs, i) -> {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("day", rs.getDate("day").toLocalDate());
            point.put("amount", money(rs.getBigDecimal("amount")));
            return point;
        }, from, deviceId);
    }

    private static Integer usedPct(Object free, Object total) {
        if (!(free instanceof Number f) || !(total instanceof Number t) || t.longValue() <= 0) return null;
        return (int) Math.round(100 - f.doubleValue() * 100.0 / t.doubleValue());
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
