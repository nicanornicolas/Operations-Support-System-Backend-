package com.ikonex.ibs_api.analytics.repository;

import com.ikonex.ibs_api.analytics.dto.AnalyticsDashboardResponse;
import com.ikonex.ibs_api.analytics.util.RevenueShareMath;
import com.ikonex.ibs_api.radius.RadacctByteMath;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tenant-scoped reads for GET /api/v1/analytics/unified that are specific to that
 * endpoint. Shared aggregates (ledger revenue, payments, churn) live in
 * {@link DashboardMetricsRepository}. A null scope means all companies.
 */
@Repository
public class UnifiedAnalyticsRepository {

    private static final String SCOPE = "CAST(:scope AS varchar) IS NULL";
    /** 4700 is the platform's own system fee income: never part of a company's, or all companies', revenue. */
    private static final String REVENUE_CODE = "((ap.account_code LIKE '4%' AND ap.account_code <> '4700') OR ap.account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))";

    private final NamedParameterJdbcTemplate jdbc;

    public UnifiedAnalyticsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    private static MapSqlParameterSource params(String scope, LocalDateTime from, LocalDateTime to) {
        return new MapSqlParameterSource().addValue("scope", scope).addValue("from", from).addValue("to", to);
    }

    /** Subscribers under the subscriber-hub definition (customer role or PPPoE account owner). */
    public long countSubscribers(String scope) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM users u
                WHERE u.deleted_at IS NULL
                  AND (UPPER(COALESCE(u.role, '')) = '05'
                       OR EXISTS (SELECT 1 FROM pppoe_accounts pa WHERE pa.customer_idxno = u.idxno))
                  AND (%s OR u.company_id = CAST(:scope AS varchar))
                """.formatted(SCOPE), new MapSqlParameterSource("scope", scope), Long.class);
        return count == null ? 0L : count;
    }

    public long countActiveSubscriptions(String scope) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM pppoe_subscriptions ps
                JOIN pppoe_accounts pa ON pa.id = ps.account_id
                WHERE ps.status = 'ACTIVE'
                  AND COALESCE(ps.is_active, TRUE) = TRUE
                  AND (%s OR pa.company_id = CAST(:scope AS varchar))
                """.formatted(SCOPE), new MapSqlParameterSource("scope", scope), Long.class);
        return count == null ? 0L : count;
    }

    /** Mean days from invoice creation to payment for invoices created in the window; null when none were paid. */
    public BigDecimal averageDaysToPay(String scope, LocalDateTime from, LocalDateTime to) {
        BigDecimal days = jdbc.queryForObject("""
                SELECT AVG(EXTRACT(EPOCH FROM (COALESCE(i.paid_at, i.updated_at) - i.created_at)) / 86400.0)
                FROM invoices i
                WHERE i.status IN ('PAID', 'SETTLED')
                  AND i.created_at >= :from AND i.created_at < :to
                  AND (%s OR i.company_id = CAST(:scope AS varchar))
                """.formatted(SCOPE), params(scope, from, to), BigDecimal.class);
        return days == null ? null : days.setScale(2, RoundingMode.HALF_UP);
    }

    /** Open invoice amount among invoices created in the window. */
    public BigDecimal uncollectedInvoices(String scope, LocalDateTime from, LocalDateTime to) {
        return money(jdbc.queryForObject("""
                SELECT COALESCE(SUM(i.amount), 0)
                FROM invoices i
                WHERE %s
                  AND i.created_at >= :from AND i.created_at < :to
                  AND (%s OR i.company_id = CAST(:scope AS varchar))
                """.formatted(DashboardMetricsRepository.OPEN_INVOICE, SCOPE), params(scope, from, to), BigDecimal.class));
    }

    /** Top PPPoE packages by GL revenue in the window (postings carry pppoe_package_id). */
    public List<AnalyticsDashboardResponse.TopPackage> topPackages(String scope, LocalDateTime from, LocalDateTime to) {
        List<AnalyticsDashboardResponse.TopPackage> rows = jdbc.query("""
                SELECT pkg.id::text AS package_id,
                       pkg.name AS package_name,
                       COALESCE(rev.revenue, 0) AS revenue_30d,
                       (SELECT COUNT(*) FROM pppoe_subscriptions sub
                          JOIN pppoe_accounts pa ON pa.id = sub.account_id
                         WHERE sub.package_id = pkg.id
                           AND sub.created_at >= :from AND sub.created_at < :to
                           AND (%s OR pa.company_id = CAST(:scope AS varchar))) AS new_subs_30d
                FROM pppoe_packages pkg
                JOIN (
                    SELECT ap.pppoe_package_id, -SUM(ap.amount) AS revenue
                    FROM account_postings ap
                    WHERE %s
                      AND ap.pppoe_package_id IS NOT NULL
                      AND ap.occurred_at >= :from AND ap.occurred_at < :to
                      AND (%s OR ap.company_id = CAST(:scope AS varchar))
                    GROUP BY ap.pppoe_package_id
                ) rev ON rev.pppoe_package_id = pkg.id
                ORDER BY rev.revenue DESC, pkg.name ASC
                LIMIT 10
                """.formatted(SCOPE, REVENUE_CODE, SCOPE), params(scope, from, to),
                (rs, i) -> AnalyticsDashboardResponse.TopPackage.builder()
                        .packageId(rs.getString("package_id"))
                        .packageName(rs.getString("package_name"))
                        .revenue30d(money(rs.getBigDecimal("revenue_30d")))
                        .newSubs30d(rs.getLong("new_subs_30d"))
                        .build());
        BigDecimal total = rows.stream().map(AnalyticsDashboardResponse.TopPackage::getRevenue30d)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        rows.forEach(row -> row.setSharePct(RevenueShareMath.sharePercent(row.getRevenue30d(), total)));
        return rows;
    }

    /** Top customers by completed PPPoE payments in the window. */
    public List<AnalyticsDashboardResponse.TopCustomer> topCustomers(String scope, LocalDateTime from, LocalDateTime to) {
        return jdbc.query("""
                SELECT pa.customer_idxno AS customer_idxno,
                       MAX(COALESCE(u.full_name, u.username, pa.username)) AS customer_name,
                       SUM(pp.amount) AS total_paid,
                       COUNT(*) AS payments
                FROM pppoe_payments pp
                JOIN pppoe_accounts pa ON pa.id = pp.account_id
                LEFT JOIN users u ON u.idxno = pa.customer_idxno
                WHERE pp.status = 'COMPLETED'
                  AND pp.created_at >= :from AND pp.created_at < :to
                  AND (%s OR pa.company_id = CAST(:scope AS varchar))
                GROUP BY pa.customer_idxno
                ORDER BY SUM(pp.amount) DESC
                LIMIT 10
                """.formatted(SCOPE), params(scope, from, to),
                (rs, i) -> AnalyticsDashboardResponse.TopCustomer.builder()
                        .customerId(rs.getString("customer_idxno"))
                        .customerName(rs.getString("customer_name"))
                        .totalPaid(money(rs.getBigDecimal("total_paid")))
                        .paymentCount(rs.getLong("payments"))
                        .build());
    }

    /**
     * GL revenue per device for the window. account_postings.router_id holds
     * network_device.id at every write site (hotspot sessions, PPPoE accounts'
     * network_device_id), despite its name. Key null = unattributed.
     */
    public Map<Long, BigDecimal> revenueByDevice(String scope, LocalDateTime from, LocalDateTime to) {
        Map<Long, BigDecimal> result = new HashMap<>();
        jdbc.query("""
                SELECT ap.router_id AS device_id, -SUM(ap.amount) AS revenue
                FROM account_postings ap
                WHERE %s
                  AND ap.occurred_at >= :from AND ap.occurred_at < :to
                  AND (%s OR ap.company_id = CAST(:scope AS varchar))
                GROUP BY ap.router_id
                """.formatted(REVENUE_CODE, SCOPE), params(scope, from, to),
                rs -> {
                    long id = rs.getLong("device_id");
                    result.put(rs.wasNull() ? null : id, money(rs.getBigDecimal("revenue")));
                });
        return result;
    }

    /**
     * Bytes (upload + download, 64-bit rollover-corrected) of RADIUS sessions that
     * started in the window, per NAS IP. Cumulative per session, so a session that
     * started in the window counts in full.
     */
    public Map<String, BigDecimal> radiusBytesByNas(LocalDateTime from, LocalDateTime to) {
        Map<String, BigDecimal> result = new HashMap<>();
        jdbc.query("""
                SELECT split_part(CAST(ra.nasipaddress AS varchar), '/', 1) AS nas_ip, SUM(%s) AS bytes
                FROM radacct ra
                WHERE ra.acctstarttime >= :from AND ra.acctstarttime < :to
                GROUP BY split_part(CAST(ra.nasipaddress AS varchar), '/', 1)
                """.formatted(RadacctByteMath.GRAND_TOTAL_PG.replace("acct", "ra.acct")),
                params(null, from, to),
                rs -> {
                    result.put(rs.getString("nas_ip"), rs.getBigDecimal("bytes"));
                });
        return result;
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
