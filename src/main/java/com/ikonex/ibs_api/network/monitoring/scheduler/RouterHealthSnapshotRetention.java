package com.ikonex.ibs_api.network.monitoring.scheduler;

import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Keeps router health snapshots at a size that stays fast to chart (owner decision, 2026-10-10).
 * One row per router every 30 seconds is about a million rows per router per year.
 * <ol>
 *   <li><b>After 30 days</b> each router-hour is replaced by one row of hourly averages,
 *       stamped at the start of the hour. Its {@code reachable} is true when the router
 *       answered at least half the hour. The charts' longest range and the uptime figures
 *       read 30 days at most, so they still see every reading.</li>
 *   <li><b>After a year</b> the hourly rows are deleted.</li>
 * </ol>
 * An hour that already has a single row is never touched again, so a repeated or concurrent
 * run does no harm. Rows are rewritten company by company: row security only lets a job
 * change the rows of the company it is bound to.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RouterHealthSnapshotRetention {

    private static final String ACTOR = "job:router-health-retention";
    /** Router-hours per statement: about 120 rows each at the default 30 s interval. */
    private static final int HOURS_PER_BATCH = 500;
    private static final int DELETE_BATCH = 5_000;
    private static final int MAX_BATCHES = 200;

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    @Value("${monitoring.snapshot-retention.enabled:true}")
    private boolean enabled;

    @Value("${monitoring.snapshot-retention.detail-days:30}")
    private int detailDays;

    @Value("${monitoring.snapshot-retention.keep-days:365}")
    private int keepDays;

    @Scheduled(cron = "${monitoring.snapshot-retention.cron:0 45 3 * * *}", zone = "Africa/Nairobi")
    public void run() {
        if (!enabled) {
            return;
        }
        try {
            int[] totals = new int[2];
            tenantRunner.forEachTenant(ACTOR, company -> {
                totals[0] += rollUpOldHours(company.getId());
                totals[1] += deleteExpired(company.getId());
            });
            log.info("ROUTER_HEALTH_RETENTION hours_rolled_up={} rows_deleted={}", totals[0], totals[1]);
        } catch (RuntimeException ex) {
            log.error("ROUTER_HEALTH_RETENTION failed: {}", ex.getMessage(), ex);
        }
    }

    /** Replaces every router-hour older than the detail period that still has several rows. */
    int rollUpOldHours(UUID tenantId) {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            int hours = jdbcTemplate.update("""
                    WITH hours AS (
                        SELECT router_id, date_trunc('hour', created_at) AS hour
                        FROM router_health_snapshots
                        WHERE tenant_id = ? AND created_at < now() - make_interval(days => ?)
                        GROUP BY 1, 2
                        HAVING count(*) > 1
                        LIMIT ?
                    ), gone AS (
                        DELETE FROM router_health_snapshots s
                        USING hours h
                        WHERE s.tenant_id = ? AND s.router_id = h.router_id
                          AND date_trunc('hour', s.created_at) = h.hour
                        RETURNING s.*
                    )
                    INSERT INTO router_health_snapshots
                        (router_id, tenant_id, created_at, reachable, cpu_usage, total_memory, free_memory,
                         temperature, active_pppoe_sessions, active_hotspot_sessions, uptime, latency_ms,
                         packet_loss_pct, total_disk, free_disk, routeros_version, wan_rx_bps, wan_tx_bps)
                    SELECT router_id, tenant_id, date_trunc('hour', created_at),
                           count(*) FILTER (WHERE reachable) * 2 >= count(*),
                           COALESCE(round(avg(cpu_usage) FILTER (WHERE reachable))::int, 0),
                           COALESCE(round(avg(total_memory) FILTER (WHERE reachable))::bigint, 0),
                           COALESCE(round(avg(free_memory) FILTER (WHERE reachable))::bigint, 0),
                           avg(temperature) FILTER (WHERE reachable),
                           round(avg(active_pppoe_sessions) FILTER (WHERE reachable))::int,
                           round(avg(active_hotspot_sessions) FILTER (WHERE reachable))::int,
                           COALESCE((array_agg(uptime ORDER BY created_at DESC) FILTER (WHERE reachable))[1], ''),
                           round(avg(latency_ms) FILTER (WHERE reachable AND latency_ms > 0))::int,
                           round(avg(packet_loss_pct))::int,
                           round(avg(total_disk) FILTER (WHERE reachable))::bigint,
                           round(avg(free_disk) FILTER (WHERE reachable))::bigint,
                           (array_agg(routeros_version ORDER BY created_at DESC) FILTER (WHERE reachable))[1],
                           round(avg(wan_rx_bps) FILTER (WHERE reachable))::bigint,
                           round(avg(wan_tx_bps) FILTER (WHERE reachable))::bigint
                    FROM gone
                    GROUP BY router_id, tenant_id, date_trunc('hour', created_at)
                    """, tenantId, detailDays, HOURS_PER_BATCH, tenantId);
            total += hours;
            if (hours < HOURS_PER_BATCH) {
                break;
            }
        }
        return total;
    }

    int deleteExpired(UUID tenantId) {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            int deleted = jdbcTemplate.update("""
                    DELETE FROM router_health_snapshots
                    WHERE idxno IN (
                        SELECT idxno FROM router_health_snapshots
                        WHERE tenant_id = ? AND created_at < now() - make_interval(days => ?)
                        LIMIT ?)
                    """, tenantId, keepDays, DELETE_BATCH);
            total += deleted;
            if (deleted < DELETE_BATCH) {
                break;
            }
        }
        return total;
    }
}
