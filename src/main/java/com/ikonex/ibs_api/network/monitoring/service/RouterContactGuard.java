package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stops NEW sales on a router the system has lost all contact with: the management checks
 * have failed for a while (an outage is open) AND no customer sign-in or accounting record has
 * come from it in that time. Its customers could still reach the portal and pay (through the
 * router's walled garden, or a portal page already open), but every sign-in goes to RADIUS
 * through the same lost connection and times out: they pay and are never connected
 * (BEESMART B - KONAMBAYA, 2026-11-03, 22 payments).
 * <p>
 * Failed management checks alone never block: the router may still be serving customers. When
 * no router at all is answering, the fault is on the platform's side, not at the sites, and
 * nothing is blocked. A fault in this check never blocks a sale.
 * </p>
 */
@Slf4j
@Component
public class RouterContactGuard {

    public static final String ROUTER_UNREACHABLE = "ROUTER_UNREACHABLE";

    public static final String MESSAGE = "This Wi-Fi hotspot cannot connect anyone right now, so no payment was "
            + "taken. Please try again later, or use another Wi-Fi network nearby.";

    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final int afterMinutes;

    /** Whether any router answered recently; read across every company by the scheduled refresh. */
    private final AtomicBoolean fleetAnswering = new AtomicBoolean(false);

    public RouterContactGuard(JdbcTemplate jdbc,
                              @Value("${hotspot.sales.block-when-unreachable:true}") boolean enabled,
                              @Value("${hotspot.sales.unreachable-after-minutes:5}") int afterMinutes) {
        this.jdbc = jdbc;
        this.enabled = enabled;
        this.afterMinutes = Math.max(1, afterMinutes);
    }

    /** @param routerId network_device.id the sale is made on; null (not identified) is never blocked */
    public void requireReachable(Long routerId) {
        if (silent(routerId)) {
            log.warn("[Sales] Purchase refused on router {}: no management contact and no customer sign-ins "
                    + "for {} minutes", routerId, afterMinutes);
            throw new CodedApiException(ROUTER_UNREACHABLE, MESSAGE, HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    /** True when the router has had neither management contact nor sign-ins for afterMinutes. */
    boolean silent(Long routerId) {
        if (!enabled || routerId == null || !fleetAnswering.get()) {
            return false;
        }
        try {
            Boolean silent = jdbc.queryForObject("""
                    SELECT EXISTS (
                               SELECT 1 FROM network_outages o
                               WHERE o.router_idxno = d.router_id
                                 AND o.status = 'IN_PROGRESS' AND o.detected_by = 'PROBE' AND o.closed_by IS NULL
                                 AND o.started_at <= (now() AT TIME ZONE 'Africa/Nairobi') - make_interval(mins => ?))
                       AND NOT EXISTS (
                               SELECT 1 FROM radacct r
                               WHERE split_part(CAST(r.nasipaddress AS varchar), '/', 1)
                                     IN (d.ip_address, split_part(coalesce(d.vpn_ip, ''), '/', 1))
                                 AND GREATEST(r.acctstarttime, r.acctupdatetime, r.acctstoptime)
                                     > LOCALTIMESTAMP - make_interval(mins => ?))
                    FROM network_device d
                    WHERE d.id = ? AND d.router_id IS NOT NULL
                    """, Boolean.class, afterMinutes, afterMinutes, routerId);
            return Boolean.TRUE.equals(silent);
        } catch (RuntimeException e) {
            // no row (router not linked), or the check failed: the sale goes ahead
            log.debug("[Sales] Router contact check skipped for router {}: {}", routerId, e.getMessage());
            return false;
        }
    }

    /** Scheduled jobs run with platform scope, so this sees every company's routers. */
    @Scheduled(fixedDelayString = "${hotspot.sales.fleet-check-ms:60000}", initialDelayString = "${hotspot.sales.fleet-check-initial-ms:30000}")
    public void refreshFleet() {
        try {
            Boolean any = jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM router_health_snapshots WHERE reachable AND created_at > now() - interval '5 minutes')",
                    Boolean.class);
            fleetAnswering.set(Boolean.TRUE.equals(any));
        } catch (RuntimeException e) {
            fleetAnswering.set(false);
            log.warn("[Sales] Fleet contact check failed, unreachable-router sales are not blocked: {}", e.getMessage());
        }
    }

    void fleetAnsweringForTest(boolean answering) {
        fleetAnswering.set(answering);
    }
}
