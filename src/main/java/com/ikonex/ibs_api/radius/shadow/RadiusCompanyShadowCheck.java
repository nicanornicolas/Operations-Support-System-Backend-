package com.ikonex.ibs_api.radius.shadow;

import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Wave 7, stage 7.2 in shadow: would company-aware RADIUS logins refuse anyone?
 * <p>
 * FreeRADIUS still accepts a login by username alone. The planned change also requires the
 * login entry to belong to the company of the router that asks. Every hour this check looks
 * at the sessions routers reported in the last hour and counts those where the router's
 * company and the login entry's company differ: each one is a customer the change would have
 * refused. The switch is made only after seven days with none.
 * </p>
 * Log lines: {@code RADIUS_SHADOW checked=… mismatches=… router_unknown=… entry_without_company=…},
 * and one {@code RADIUS_SHADOW_MISMATCH} line per user with a mismatch; then
 * {@code RADIUS_WRITE_SHADOW kinds=… seen_last_hour=…} (see {@link #reportWriteShadow}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RadiusCompanyShadowCheck {

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    @Scheduled(cron = "${radius.shadow-check.cron:0 7 * * * *}", zone = "Africa/Nairobi")
    public void checkLastHour() {
        try {
            tenantRunner.callAsPlatform("job:radius-shadow", () -> {
                run();
                reportWriteShadow();
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("RADIUS_SHADOW check failed: {}", e.getMessage());
        }
    }

    void run() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                WITH recent AS (
                    SELECT DISTINCT ON (a.username, a.nasipaddress)
                           a.username,
                           a.nasipaddress,
                           app.tenant_for_router_address(a.nasipaddress::text) AS router_company,
                           (SELECT c.tenant_id FROM radcheck c
                             WHERE c.username = a.username AND c.tenant_id IS NOT NULL LIMIT 1) AS entry_company
                      FROM radacct a
                     WHERE coalesce(a.acctupdatetime, a.acctstarttime) > now() - interval '1 hour'
                )
                SELECT username, nasipaddress,
                       (SELECT code FROM companies WHERE id = router_company) AS router_company,
                       (SELECT code FROM companies WHERE id = entry_company) AS entry_company
                  FROM recent
                """);
        int mismatches = 0, routerUnknown = 0, entryWithout = 0;
        for (Map<String, Object> row : rows) {
            Object router = row.get("router_company");
            Object entry = row.get("entry_company");
            if (router == null) {
                routerUnknown++;
            } else if (entry == null) {
                entryWithout++;
            } else if (!router.equals(entry)) {
                mismatches++;
                log.warn("RADIUS_SHADOW_MISMATCH user={} router={} router_company={} entry_company={}",
                        row.get("username"), row.get("nasipaddress"), router, entry);
            }
        }
        log.info("RADIUS_SHADOW checked={} mismatches={} router_unknown={} entry_without_company={}",
                rows.size(), mismatches, routerUnknown, entryWithout);
    }

    /**
     * Stage 7.3 in shadow: application writes to the RADIUS tables that row security would
     * have refused or skipped, recorded by the database (V2026101201). The tables are
     * secured only after days with {@code kinds=0}.
     */
    void reportWriteShadow() {
        List<Map<String, Object>> kinds = jdbcTemplate.queryForList("""
                SELECT table_name, operation, scope, problem, times, sample_username,
                       (last_seen > now() - interval '1 hour') AS recent
                  FROM app.radius_write_shadow
                 ORDER BY last_seen DESC
                """);
        long recent = kinds.stream().filter(kind -> Boolean.TRUE.equals(kind.get("recent"))).count();
        log.info("RADIUS_WRITE_SHADOW kinds={} seen_last_hour={}", kinds.size(), recent);
        for (Map<String, Object> kind : kinds) {
            log.warn("RADIUS_WRITE_SHADOW_PROBLEM table={} operation={} bound={} problem={} times={} sample_user={} last_hour={}",
                    kind.get("table_name"), kind.get("operation"), kind.get("scope"), kind.get("problem"),
                    kind.get("times"), kind.get("sample_username"), kind.get("recent"));
        }
    }
}
