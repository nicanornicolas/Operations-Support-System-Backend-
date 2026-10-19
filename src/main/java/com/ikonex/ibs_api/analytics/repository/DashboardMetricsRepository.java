package com.ikonex.ibs_api.analytics.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Tenant-scoped aggregates shared by the admin dashboard and unified analytics.
 * <p>
 * Definitions (BACKEND_API_CONCERNS #1, #5):
 * <ul>
 *   <li><b>Revenue</b> is general-ledger revenue: credits to 4xxx accounts
 *       (credit-normal, so revenue = -SUM(amount)). Postings are written only by
 *       the committed payment callback, so this reconciles with the ledger and
 *       never uses package catalog prices.</li>
 *   <li><b>Collected payments</b> come from the payment tables: PPPoE payments with
 *       status COMPLETED and hotspot/TV trigger payments whose status is COMPLETED
 *       or PAID_* (money received even if GL posting or provisioning is still
 *       pending). {@code trigger_payments.issuccessfull} is not used: it is true on
 *       rows that are still PENDING.</li>
 *   <li><b>Failed payments</b>: PPPoE FAILED/CANCELLED and trigger payments with a
 *       FAILED* or INITIATION_FAILED status.</li>
 * </ul>
 * All windows are [from, to) in Africa/Nairobi wall-clock time, which is how the
 * timestamp columns are stored. A null scope means all companies (SYSADMIN).
 */
@Repository
public class DashboardMetricsRepository {

    /** 4700 is the platform's own system fee income: never part of a company's, or all companies', revenue. */

    private static final String REVENUE_CODE = "((ap.account_code LIKE '4%' AND ap.account_code <> '4700') OR ap.account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))";
    private static final String EXPENSE_CODE = "(ap.account_code LIKE '5%' OR ap.account_code LIKE '6%' OR ap.account_code LIKE '7%' OR ap.account_code = 'BAD_DEBT_EXPENSE')";
    private static final String TRIGGER_PAID = "(tp.status = 'COMPLETED' OR tp.status LIKE 'PAID%')";
    private static final String TRIGGER_FAILED = "(tp.status LIKE 'FAILED%' OR tp.status = 'INITIATION_FAILED')";
    private static final String SCOPE = "CAST(:scope AS varchar) IS NULL";
    /** Open (not yet paid) invoice statuses; the single definition of "outstanding" for both dashboards. */
    public static final String OPEN_INVOICE = "UPPER(i.status) IN ('UNPAID', 'PENDING', 'OVERDUE')";

    private final NamedParameterJdbcTemplate jdbc;

    public DashboardMetricsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    public record DailyAmount(LocalDate day, BigDecimal amount, long count) {
    }

    public record LedgerTotals(BigDecimal revenue, BigDecimal pppoe, BigDecimal hotspot, BigDecimal tv,
                               BigDecimal other, long pppoeCount, long hotspotCount, long tvCount, long otherCount,
                               BigDecimal expenses, BigDecimal badDebt) {
    }

    public record PaymentTotals(BigDecimal collectedAmount, long collectedCount, long failedCount,
                                BigDecimal mpesaAmount, long mpesaCount, BigDecimal cashAmount, long cashCount,
                                BigDecimal bankAmount, long bankCount, BigDecimal otherAmount, long otherCount) {
    }

    public record MonthlyTrend(LocalDate monthStart, BigDecimal revenue, BigDecimal collected, long subscribersAtMonthEnd) {
    }

    private static MapSqlParameterSource params(String scope, LocalDateTime from, LocalDateTime to) {
        return new MapSqlParameterSource()
                .addValue("scope", scope)
                .addValue("from", from)
                .addValue("to", to);
    }

    /** Dense daily GL revenue for [fromDate, toDate] inclusive; days with no postings are 0.00. */
    public List<DailyAmount> ledgerRevenueDaily(String scope, LocalDate fromDate, LocalDate toDate) {
        String sql = """
                WITH days AS (
                    SELECT CAST(d AS date) AS day
                    FROM generate_series(CAST(:fromDate AS date), CAST(:toDate AS date), interval '1 day') d
                )
                SELECT days.day,
                       COALESCE(-SUM(ap.amount), 0) AS amount,
                       COUNT(ap.id) AS postings
                FROM days
                LEFT JOIN account_postings ap
                       ON ap.occurred_at >= days.day
                      AND ap.occurred_at < days.day + 1
                      AND %s
                      AND (%s OR ap.company_id = CAST(:scope AS varchar))
                GROUP BY days.day
                ORDER BY days.day
                """.formatted(REVENUE_CODE, SCOPE);
        return jdbc.query(sql, new MapSqlParameterSource()
                        .addValue("scope", scope)
                        .addValue("fromDate", Date.valueOf(fromDate))
                        .addValue("toDate", Date.valueOf(toDate)),
                (rs, i) -> new DailyAmount(rs.getDate("day").toLocalDate(), money(rs.getBigDecimal("amount")),
                        rs.getLong("postings")));
    }

    /**
     * GL totals for [from, to). Revenue buckets follow AccountingService's canonical
     * chart of accounts, first match wins: TV (4130 or service_type TV), PPPoE (4200 /
     * legacy PPPOE_REVENUE), hotspot (4100 / legacy HOTSPOT_REVENUE; also where
     * GENERIC_REVENUE lands), other 4xxx.
     */
    public LedgerTotals ledgerTotals(String scope, LocalDateTime from, LocalDateTime to) {
        String sql = """
                WITH p AS (
                    SELECT ap.amount,
                           %s AS is_revenue,
                           %s AS is_expense,
                           ap.account_code IN ('6500', 'BAD_DEBT_EXPENSE') AS is_bad_debt,
                           CASE
                               WHEN ap.account_code = '4130' OR UPPER(COALESCE(ap.service_type, '')) = 'TV' THEN 'tv'
                               WHEN ap.account_code IN ('4200', 'PPPOE_REVENUE') THEN 'pppoe'
                               WHEN ap.account_code IN ('4100', 'HOTSPOT_REVENUE') THEN 'hotspot'
                               ELSE 'other'
                           END AS bucket
                    FROM account_postings ap
                    WHERE ap.occurred_at >= :from AND ap.occurred_at < :to
                      AND (%s OR ap.company_id = CAST(:scope AS varchar))
                )
                SELECT COALESCE(-SUM(amount) FILTER (WHERE is_revenue), 0) AS revenue,
                       COALESCE(-SUM(amount) FILTER (WHERE is_revenue AND bucket = 'pppoe'), 0) AS pppoe,
                       COALESCE(-SUM(amount) FILTER (WHERE is_revenue AND bucket = 'hotspot'), 0) AS hotspot,
                       COALESCE(-SUM(amount) FILTER (WHERE is_revenue AND bucket = 'tv'), 0) AS tv,
                       COALESCE(-SUM(amount) FILTER (WHERE is_revenue AND bucket = 'other'), 0) AS other,
                       COUNT(*) FILTER (WHERE is_revenue AND bucket = 'pppoe') AS pppoe_count,
                       COUNT(*) FILTER (WHERE is_revenue AND bucket = 'hotspot') AS hotspot_count,
                       COUNT(*) FILTER (WHERE is_revenue AND bucket = 'tv') AS tv_count,
                       COUNT(*) FILTER (WHERE is_revenue AND bucket = 'other') AS other_count,
                       COALESCE(SUM(amount) FILTER (WHERE is_expense), 0) AS expenses,
                       COALESCE(SUM(ABS(amount)) FILTER (WHERE is_bad_debt), 0) AS bad_debt
                FROM p
                """.formatted(REVENUE_CODE, EXPENSE_CODE, SCOPE);
        return jdbc.queryForObject(sql, params(scope, from, to), (rs, i) -> new LedgerTotals(
                money(rs.getBigDecimal("revenue")),
                money(rs.getBigDecimal("pppoe")),
                money(rs.getBigDecimal("hotspot")),
                money(rs.getBigDecimal("tv")),
                money(rs.getBigDecimal("other")),
                rs.getLong("pppoe_count"),
                rs.getLong("hotspot_count"),
                rs.getLong("tv_count"),
                rs.getLong("other_count"),
                money(rs.getBigDecimal("expenses")),
                money(rs.getBigDecimal("bad_debt"))));
    }

    /** Payment-table activity for [from, to). */
    public PaymentTotals paymentTotals(String scope, LocalDateTime from, LocalDateTime to) {
        String sql = """
                WITH pay AS (
                    SELECT pp.amount,
                           pp.status = 'COMPLETED' AS paid,
                           pp.status IN ('FAILED', 'CANCELLED') AS failed,
                           CASE
                               WHEN LOWER(COALESCE(pp.payment_channel, 'mpesa')) IN ('m-pesa', 'mpesa', 'm_pesa') THEN 'mpesa'
                               WHEN LOWER(pp.payment_channel) = 'cash' THEN 'cash'
                               WHEN LOWER(pp.payment_channel) = 'bank' THEN 'bank'
                               ELSE 'other'
                           END AS method
                    FROM pppoe_payments pp
                    LEFT JOIN pppoe_accounts pa ON pa.id = pp.account_id
                    WHERE pp.created_at >= :from AND pp.created_at < :to
                      AND (%s OR pa.company_id = CAST(:scope AS varchar))
                    UNION ALL
                    SELECT tp.amount,
                           %s AS paid,
                           %s AS failed,
                           CASE WHEN LOWER(COALESCE(tp.paymentmode, 'mpesa')) IN ('m-pesa', 'mpesa', 'm_pesa') THEN 'mpesa'
                                ELSE 'other' END AS method
                    FROM trigger_payments tp
                    WHERE tp.datecreated >= :from AND tp.datecreated < :to
                      AND (%s OR tp.company_id = CAST(:scope AS varchar))
                )
                SELECT COALESCE(SUM(amount) FILTER (WHERE paid), 0) AS collected_amount,
                       COUNT(*) FILTER (WHERE paid) AS collected_count,
                       COUNT(*) FILTER (WHERE failed) AS failed_count,
                       COALESCE(SUM(amount) FILTER (WHERE paid AND method = 'mpesa'), 0) AS mpesa_amount,
                       COUNT(*) FILTER (WHERE paid AND method = 'mpesa') AS mpesa_count,
                       COALESCE(SUM(amount) FILTER (WHERE paid AND method = 'cash'), 0) AS cash_amount,
                       COUNT(*) FILTER (WHERE paid AND method = 'cash') AS cash_count,
                       COALESCE(SUM(amount) FILTER (WHERE paid AND method = 'bank'), 0) AS bank_amount,
                       COUNT(*) FILTER (WHERE paid AND method = 'bank') AS bank_count,
                       COALESCE(SUM(amount) FILTER (WHERE paid AND method = 'other'), 0) AS other_amount,
                       COUNT(*) FILTER (WHERE paid AND method = 'other') AS other_count
                FROM pay
                """.formatted(SCOPE, TRIGGER_PAID, TRIGGER_FAILED, SCOPE);
        return jdbc.queryForObject(sql, params(scope, from, to), (rs, i) -> new PaymentTotals(
                money(rs.getBigDecimal("collected_amount")),
                rs.getLong("collected_count"),
                rs.getLong("failed_count"),
                money(rs.getBigDecimal("mpesa_amount")),
                rs.getLong("mpesa_count"),
                money(rs.getBigDecimal("cash_amount")),
                rs.getLong("cash_count"),
                money(rs.getBigDecimal("bank_amount")),
                rs.getLong("bank_count"),
                money(rs.getBigDecimal("other_amount")),
                rs.getLong("other_count")));
    }

    /**
     * Twelve calendar months ending with the month of {@code lastMonthStart}: GL revenue,
     * collected payments, and subscribers created on or before the month end.
     */
    public List<MonthlyTrend> monthlyTrend(String scope, LocalDate lastMonthStart, int months) {
        String sql = """
                WITH months AS (
                    SELECT CAST(m AS date) AS month_start,
                           CAST(m + interval '1 month' AS date) AS next_month
                    FROM generate_series(CAST(:first AS date), CAST(:last AS date), interval '1 month') m
                )
                SELECT mo.month_start,
                       (SELECT COALESCE(-SUM(ap.amount), 0) FROM account_postings ap
                         WHERE ap.occurred_at >= mo.month_start AND ap.occurred_at < mo.next_month
                           AND %s AND (%s OR ap.company_id = CAST(:scope AS varchar))) AS revenue,
                       (SELECT COALESCE(SUM(pp.amount), 0) FROM pppoe_payments pp
                          LEFT JOIN pppoe_accounts pa ON pa.id = pp.account_id
                         WHERE pp.status = 'COMPLETED'
                           AND pp.created_at >= mo.month_start AND pp.created_at < mo.next_month
                           AND (%s OR pa.company_id = CAST(:scope AS varchar)))
                     + (SELECT COALESCE(SUM(tp.amount), 0) FROM trigger_payments tp
                         WHERE %s
                           AND tp.datecreated >= mo.month_start AND tp.datecreated < mo.next_month
                           AND (%s OR tp.company_id = CAST(:scope AS varchar))) AS collected,
                       (SELECT COUNT(*) FROM users u
                         WHERE u.deleted_at IS NULL
                           AND u.created_at < mo.next_month
                           AND (UPPER(COALESCE(u.role, '')) = '05'
                                OR EXISTS (SELECT 1 FROM pppoe_accounts pa2 WHERE pa2.customer_idxno = u.idxno))
                           AND (%s OR u.company_id = CAST(:scope AS varchar))) AS subscribers
                FROM months mo
                ORDER BY mo.month_start
                """.formatted(REVENUE_CODE, SCOPE, SCOPE, TRIGGER_PAID, SCOPE, SCOPE);
        return jdbc.query(sql, new MapSqlParameterSource()
                        .addValue("scope", scope)
                        .addValue("first", Date.valueOf(lastMonthStart.minusMonths(months - 1L)))
                        .addValue("last", Date.valueOf(lastMonthStart)),
                (rs, i) -> new MonthlyTrend(rs.getDate("month_start").toLocalDate(),
                        money(rs.getBigDecimal("revenue")), money(rs.getBigDecimal("collected")),
                        rs.getLong("subscribers")));
    }

    /** Invoice amounts due in [fromDate, toDate] (expected billing) and all UNPAID amounts (outstanding now). */
    public BigDecimal[] invoiceExpectedAndOutstanding(String scope, LocalDate fromDate, LocalDate toDate) {
        String sql = """
                SELECT COALESCE(SUM(i.amount) FILTER (WHERE i.due_date BETWEEN :fromDate AND :toDate), 0) AS expected,
                       COALESCE(SUM(i.amount) FILTER (WHERE %s), 0) AS outstanding
                FROM invoices i
                WHERE (%s OR i.company_id = CAST(:scope AS varchar))
                """.formatted(OPEN_INVOICE, SCOPE);
        return jdbc.queryForObject(sql, new MapSqlParameterSource()
                        .addValue("scope", scope)
                        .addValue("fromDate", Date.valueOf(fromDate))
                        .addValue("toDate", Date.valueOf(toDate)),
                (rs, i) -> new BigDecimal[]{money(rs.getBigDecimal("expected")), money(rs.getBigDecimal("outstanding"))});
    }

    /**
     * 30-day churn: accounts whose subscription was ACTIVE at window start and that
     * have no subscription reaching past the window end-or-today, divided by accounts
     * active at window start. Null when no account was active at the start.
     */
    public BigDecimal churnRatePercent(String scope, LocalDate windowStart, LocalDate today) {
        String sql = """
                WITH base AS (
                    SELECT DISTINCT pa.id
                    FROM pppoe_accounts pa
                    JOIN pppoe_subscriptions ps ON ps.account_id = pa.id
                    WHERE ps.start_date <= :start AND ps.expiry_date >= :start
                      AND (%s OR pa.company_id = CAST(:scope AS varchar))
                ),
                retained AS (
                    SELECT DISTINCT b.id
                    FROM base b
                    JOIN pppoe_subscriptions ps ON ps.account_id = b.id
                    WHERE ps.expiry_date >= :today
                )
                SELECT (SELECT COUNT(*) FROM base) AS base_count,
                       (SELECT COUNT(*) FROM base) - (SELECT COUNT(*) FROM retained) AS churned
                """.formatted(SCOPE);
        return jdbc.queryForObject(sql, new MapSqlParameterSource()
                        .addValue("scope", scope)
                        .addValue("start", Date.valueOf(windowStart))
                        .addValue("today", Date.valueOf(today)),
                (rs, i) -> {
                    long base = rs.getLong("base_count");
                    return base == 0 ? null : BigDecimal.valueOf(rs.getLong("churned") * 100L)
                            .divide(BigDecimal.valueOf(base), 2, RoundingMode.HALF_UP);
                });
    }

    /**
     * Mean duration in minutes of RADIUS sessions that ended in [from, to); null when none
     * ended. Company-scoped callers see PPPoE sessions only (hotspot/TV RADIUS users carry
     * no company); SYSADMIN's unscoped view includes every RADIUS session.
     */
    public BigDecimal averageSessionMinutes(String scope, LocalDateTime from, LocalDateTime to) {
        String sql = """
                SELECT AVG(ra.acctsessiontime) / 60.0 AS minutes
                FROM radacct ra
                WHERE ra.acctstoptime >= :from AND ra.acctstoptime < :to
                  AND ra.acctsessiontime IS NOT NULL
                  AND (%s OR EXISTS (SELECT 1 FROM pppoe_accounts pa
                                     WHERE pa.username = ra.username
                                       AND pa.company_id = CAST(:scope AS varchar)))
                """.formatted(SCOPE);
        BigDecimal minutes = jdbc.queryForObject(sql, params(scope, from, to), BigDecimal.class);
        return minutes == null ? null : minutes.setScale(1, RoundingMode.HALF_UP);
    }

    /**
     * Operational alert counters for [from, to). Values the source cannot attribute to a
     * company (orphaned M-Pesa callbacks carry only a checkout id) are returned only
     * for the unscoped (SYSADMIN) view; scoped callers get null for them.
     */
    public AlertCounts alertCounts(String scope, LocalDateTime from, LocalDateTime to, LocalDateTime now) {
        String sql = """
                SELECT
                    -- Rejected sign-ins are kept 24 hours (owner decision 2026-10-18), so this
                    -- counts the last 24 hours whatever the period asked for.
                    (SELECT COUNT(*) FROM radpostauth rp
                     WHERE rp.reply = 'Access-Reject'
                       AND rp.authdate >= now() - interval '24 hours'
                       AND (%s OR EXISTS (SELECT 1 FROM pppoe_accounts pa
                                          WHERE pa.username = rp.username
                                            AND pa.company_id = CAST(:scope AS varchar)))) AS failed_pppoe,
                    (SELECT COUNT(*) FROM hotspot_session hs
                     WHERE hs.session_status = 'FAILED'
                       AND hs.created_at >= :from AND hs.created_at < :to
                       AND (%s OR hs.company_id = CAST(:scope AS varchar))) AS failed_hotspot,
                    (SELECT COUNT(*) FROM orphaned_mpesa_callbacks oc
                     WHERE oc.received_at >= :from AND oc.received_at < :to) AS orphaned_callbacks,
                    (SELECT COUNT(*) FROM sms_messages sm
                     WHERE UPPER(sm.status) LIKE 'FAIL%%'
                       AND sm.sent_at >= CAST(:from AS timestamp) AT TIME ZONE 'Africa/Nairobi'
                       AND sm.sent_at < CAST(:to AS timestamp) AT TIME ZONE 'Africa/Nairobi'
                       AND (%s OR sm.company_id = CAST(:scope AS varchar))) AS sms_failures,
                    (SELECT COUNT(*) FROM tickets t
                     WHERE COALESCE(t.is_active, TRUE)
                       AND UPPER(t.status) NOT IN ('CLOSED', 'RESOLVED')
                       AND (%s OR t.company_id = CAST(:scope AS varchar))) AS open_tickets,
                    (SELECT COUNT(*) FROM tickets t
                     WHERE COALESCE(t.is_active, TRUE)
                       AND UPPER(t.status) NOT IN ('CLOSED', 'RESOLVED')
                       AND t.sla_deadline IS NOT NULL AND t.sla_deadline < :now
                       AND (%s OR t.company_id = CAST(:scope AS varchar))) AS sla_breaches
                """.formatted(SCOPE, SCOPE, SCOPE, SCOPE, SCOPE);
        return jdbc.queryForObject(sql, params(scope, from, to).addValue("now", now), (rs, i) -> new AlertCounts(
                rs.getLong("failed_pppoe"),
                rs.getLong("failed_hotspot"),
                scope == null ? rs.getLong("orphaned_callbacks") : null,
                rs.getLong("sms_failures"),
                rs.getLong("open_tickets"),
                rs.getLong("sla_breaches")));
    }

    public record AlertCounts(long failedPppoeSessions, long failedHotspotSessions, Long failedPaymentCallbacks,
                              long smsFailures, long openTickets, long slaBreaches) {
    }

    /** Catalog counts in scope: net_packages owned by the company plus PPPoE packages used by its accounts. */
    public long[] packageCounts(String scope) {
        String sql = """
                WITH pk AS (
                    SELECT np.active_status AS active
                    FROM net_packages np
                    WHERE (%s OR np.company_id = CAST(:scope AS varchar))
                    UNION ALL
                    SELECT pp.is_active
                    FROM pppoe_packages pp
                    WHERE %s
                       OR EXISTS (SELECT 1 FROM pppoe_subscriptions ps
                                  JOIN pppoe_accounts pa ON pa.id = ps.account_id
                                  WHERE ps.package_id = pp.id AND pa.company_id = CAST(:scope AS varchar))
                )
                SELECT COUNT(*) AS total, COUNT(*) FILTER (WHERE COALESCE(active, FALSE)) AS active FROM pk
                """.formatted(SCOPE, SCOPE);
        return jdbc.queryForObject(sql, new MapSqlParameterSource("scope", scope),
                (rs, i) -> new long[]{rs.getLong("total"), rs.getLong("active")});
    }

    /** Subscribers (hub definition) in scope that own a PPPoE account. */
    public long pppoeSubscriberCount(String scope) {
        String sql = """
                SELECT COUNT(DISTINCT pa.customer_idxno)
                FROM pppoe_accounts pa
                WHERE pa.customer_idxno IS NOT NULL
                  AND (%s OR pa.company_id = CAST(:scope AS varchar))
                """.formatted(SCOPE);
        Long count = jdbc.queryForObject(sql, new MapSqlParameterSource("scope", scope), Long.class);
        return count == null ? 0L : count;
    }

    static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
