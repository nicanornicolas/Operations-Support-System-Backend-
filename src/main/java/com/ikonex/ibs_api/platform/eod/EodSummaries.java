package com.ikonex.ibs_api.platform.eod;

import com.ikonex.ibs_api.domain.company.entity.Company;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Builds one company's daily summaries for a range of business dates, the way a core banking
 * end of day builds its balance tables: delete the company's rows for those dates, then insert
 * them again from the raw tables. Running it twice gives the same result.
 * <p>
 * Must run bound to the company (TenantRunner.runForTenant): row security then lets every
 * statement read and write that company's rows only.
 * </p>
 * Definitions follow AnalyticsReportRepository so the screens agree:
 * <ul>
 *   <li>A payment is received when trigger_payments.status is COMPLETED or PAID_*, or
 *       pppoe_payments.status is COMPLETED; it belongs to the day it was requested.</li>
 *   <li>A router is network_device.id (router health uses network_routers.idxno).</li>
 *   <li>A session belongs to the day it started; its traffic is counted there in full.</li>
 *   <li>Ledger postings are debit positive, credit negative.</li>
 * </ul>
 * Times are Africa/Nairobi wall clock, as the columns are stored.
 */
@Component
@RequiredArgsConstructor
public class EodSummaries {

    private static final String GIGAWORD = "4294967296";

    private final JdbcTemplate jdbcTemplate;

    public long payments(Company company, LocalDate from, LocalDate to) {
        UUID tenant = company.getId();
        jdbcTemplate.update("DELETE FROM eod_payments_daily WHERE tenant_id = ? AND business_date BETWEEN ? AND ?",
                tenant, Date.valueOf(from), Date.valueOf(to));
        return jdbcTemplate.update("""
                INSERT INTO eod_payments_daily (tenant_id, company_id, business_date, router_id, source,
                                                prompts, paid_count, paid_amount)
                SELECT ?, ?, x.day, x.router_id, x.source,
                       count(*), count(*) FILTER (WHERE x.paid),
                       COALESCE(sum(x.amount) FILTER (WHERE x.paid), 0)
                  FROM (
                        SELECT CAST(tp.datecreated AS date) AS day,
                               COALESCE(tp.router_id, 0) AS router_id,
                               CASE WHEN UPPER(COALESCE(tp.package_category, '')) = 'TV' OR UPPER(COALESCE(np.service_type, '')) = 'TV'
                                    THEN 'TV' ELSE 'HOTSPOT' END AS source,
                               (tp.status = 'COMPLETED' OR tp.status LIKE 'PAID%') AS paid,
                               COALESCE(tp.amount, np.price, 0) AS amount
                          FROM trigger_payments tp
                          LEFT JOIN net_packages np ON np.idxno = tp.package_id
                         WHERE tp.datecreated >= ? AND tp.datecreated < ?
                        UNION ALL
                        SELECT CAST(pp.created_at AS date),
                               COALESCE(pa.network_device_id, 0),
                               'PPPOE',
                               pp.status = 'COMPLETED',
                               COALESCE(pp.amount, 0)
                          FROM pppoe_payments pp
                          JOIN pppoe_accounts pa ON pa.id = pp.account_id
                         WHERE pp.created_at >= ? AND pp.created_at < ?
                       ) x
                 GROUP BY x.day, x.router_id, x.source
                """, tenant, company.getCode(), start(from), end(to), start(from), end(to));
    }

    public long sessions(Company company, LocalDate from, LocalDate to) {
        UUID tenant = company.getId();
        jdbcTemplate.update("DELETE FROM eod_sessions_daily WHERE tenant_id = ? AND business_date BETWEEN ? AND ?",
                tenant, Date.valueOf(from), Date.valueOf(to));
        // radacct_all: a rebuild of an old day still finds sessions already moved to history
        return jdbcTemplate.update("""
                INSERT INTO eod_sessions_daily (tenant_id, company_id, business_date, router_id, sessions,
                                                open_sessions, users, devices, seconds, bytes_up, bytes_down)
                SELECT ?, ?, CAST(ra.acctstarttime AS date), COALESCE(nd.id, 0),
                       count(*),
                       count(*) FILTER (WHERE ra.acctstoptime IS NULL),
                       count(DISTINCT ra.username),
                       count(DISTINCT UPPER(NULLIF(ra.callingstationid, ''))),
                       COALESCE(sum(ra.acctsessiontime), 0),
                       COALESCE(sum(COALESCE(ra.acctinputgigawords, 0) * %1$s + COALESCE(ra.acctinputoctets, 0)), 0),
                       COALESCE(sum(COALESCE(ra.acctoutputgigawords, 0) * %1$s + COALESCE(ra.acctoutputoctets, 0)), 0)
                  FROM radacct_all ra
                  LEFT JOIN pppoe_accounts pa ON pa.username = ra.username
                  LEFT JOIN LATERAL (
                        SELECT nd0.id
                          FROM network_device nd0
                         WHERE nd0.id = pa.network_device_id
                            OR split_part(CAST(ra.nasipaddress AS varchar), '/', 1) = nd0.vpn_ip
                            OR split_part(CAST(ra.nasipaddress AS varchar), '/', 1) = split_part(nd0.ip_address, '/', 1)
                         ORDER BY CASE WHEN nd0.id = pa.network_device_id THEN 0 ELSE 1 END, nd0.id
                         LIMIT 1
                  ) nd ON true
                 WHERE ra.acctstarttime >= ? AND ra.acctstarttime < ?
                 GROUP BY 3, 4
                """.formatted(GIGAWORD), tenant, company.getCode(), start(from), end(to));
    }

    public long routers(Company company, LocalDate from, LocalDate to) {
        UUID tenant = company.getId();
        jdbcTemplate.update("DELETE FROM eod_router_daily WHERE tenant_id = ? AND business_date BETWEEN ? AND ?",
                tenant, Date.valueOf(from), Date.valueOf(to));
        return jdbcTemplate.update("""
                INSERT INTO eod_router_daily (tenant_id, company_id, business_date, router_id, readings,
                                              reachable_readings, uptime_pct, avg_cpu, max_cpu,
                                              avg_latency_ms, max_latency_ms)
                SELECT ?, ?, CAST(s.created_at AT TIME ZONE 'Africa/Nairobi' AS date), s.router_id,
                       count(*),
                       count(*) FILTER (WHERE s.reachable),
                       round(100.0 * count(*) FILTER (WHERE s.reachable) / count(*), 2),
                       round(avg(s.cpu_usage) FILTER (WHERE s.reachable), 1),
                       max(s.cpu_usage) FILTER (WHERE s.reachable),
                       round(avg(s.latency_ms) FILTER (WHERE s.reachable), 1),
                       max(s.latency_ms) FILTER (WHERE s.reachable)
                  FROM router_health_snapshots s
                 WHERE s.created_at >= (CAST(? AS timestamp) AT TIME ZONE 'Africa/Nairobi')
                   AND s.created_at <  (CAST(? AS timestamp) AT TIME ZONE 'Africa/Nairobi')
                 GROUP BY 3, 4
                """, tenant, company.getCode(), start(from), end(to));
    }

    /**
     * Ledger movements per day, then the balances from {@code from} onwards. On the first run
     * for a company the movements are built from its very first posting, so every balance
     * carries the right opening.
     */
    public long ledger(Company company, LocalDate from, LocalDate to) {
        UUID tenant = company.getId();
        Boolean built = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM eod_ledger_daily WHERE tenant_id = ?)", Boolean.class, tenant);
        LocalDate dailyFrom = from;
        if (!Boolean.TRUE.equals(built)) {
            Date first = jdbcTemplate.queryForObject(
                    "SELECT CAST(min(occurred_at) AS date) FROM account_postings", Date.class);
            if (first == null) {
                return 0;
            }
            dailyFrom = first.toLocalDate().isBefore(from) ? first.toLocalDate() : from;
        }

        jdbcTemplate.update("DELETE FROM eod_ledger_daily WHERE tenant_id = ? AND business_date BETWEEN ? AND ?",
                tenant, Date.valueOf(dailyFrom), Date.valueOf(to));
        long rows = jdbcTemplate.update("""
                INSERT INTO eod_ledger_daily (tenant_id, company_id, business_date, account_code, router_id,
                                              postings, debit, credit)
                SELECT ?, ?, CAST(ap.occurred_at AS date), ap.account_code, COALESCE(ap.router_id, 0),
                       count(*),
                       COALESCE(sum(ap.amount) FILTER (WHERE ap.amount > 0), 0),
                       COALESCE(-sum(ap.amount) FILTER (WHERE ap.amount < 0), 0)
                  FROM account_postings ap
                 WHERE ap.occurred_at >= ? AND ap.occurred_at < ?
                 GROUP BY 3, 4, 5
                """, tenant, company.getCode(), start(dailyFrom), end(to));

        // Balances: every day with movement from dailyFrom on, opening from the last balance before it.
        jdbcTemplate.update("DELETE FROM eod_ledger_balances WHERE tenant_id = ? AND business_date >= ?",
                tenant, Date.valueOf(dailyFrom));
        rows += jdbcTemplate.update("""
                WITH opening AS (
                    SELECT DISTINCT ON (account_code) account_code, closing
                      FROM eod_ledger_balances
                     WHERE tenant_id = ? AND business_date < ?
                     ORDER BY account_code, business_date DESC
                ), daily AS (
                    SELECT account_code, business_date, sum(debit) AS debit, sum(credit) AS credit
                      FROM eod_ledger_daily
                     WHERE tenant_id = ? AND business_date >= ?
                     GROUP BY account_code, business_date
                ), running AS (
                    SELECT d.account_code, d.business_date, d.debit, d.credit,
                           COALESCE(o.closing, 0)
                             + sum(d.debit - d.credit) OVER (PARTITION BY d.account_code ORDER BY d.business_date) AS closing
                      FROM daily d
                      LEFT JOIN opening o ON o.account_code = d.account_code
                )
                INSERT INTO eod_ledger_balances (tenant_id, company_id, account_code, business_date,
                                                 opening, debit, credit, closing)
                SELECT ?, ?, account_code, business_date, closing - (debit - credit), debit, credit, closing
                  FROM running
                """, tenant, Date.valueOf(dailyFrom), tenant, Date.valueOf(dailyFrom), tenant, company.getCode());
        return rows;
    }

    private static Timestamp start(LocalDate day) {
        return Timestamp.valueOf(day.atStartOfDay());
    }

    /** Exclusive end: the start of the day after. */
    private static Timestamp end(LocalDate day) {
        return Timestamp.valueOf(day.plusDays(1).atStartOfDay());
    }
}
