package com.ikonex.ibs_api.analytics.repository;

import com.ikonex.ibs_api.analytics.dto.AnalyticsDashboardResponse;
import com.ikonex.ibs_api.analytics.util.RevenueShareMath;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

@Repository
@RequiredArgsConstructor
public class UnifiedAnalyticsRepository {

    private final JdbcTemplate jdbcTemplate;

    public long countSubscribers() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Long.class);
    }

    public long countActiveSubscriptions() {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM pppoe_subscriptions
                WHERE status = 'ACTIVE'
                  AND COALESCE(is_active, TRUE) = TRUE
                """, Long.class);
    }

    public BigDecimal averageDaysToPay(LocalDateTime from, LocalDateTime to) {
        return jdbcTemplate.queryForObject("""
                SELECT COALESCE(AVG(EXTRACT(EPOCH FROM (COALESCE(paid_at, updated_at) - created_at)) / 86400.0), 0)
                FROM invoices
                WHERE status IN ('PAID', 'SETTLED')
                  AND created_at BETWEEN ? AND ?
                """, BigDecimal.class, from, to);
    }

    public BigDecimal uncollectedInvoices(LocalDateTime from, LocalDateTime to) {
        return jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount), 0)
                FROM invoices
                WHERE status IN ('UNPAID', 'PENDING', 'OVERDUE')
                  AND created_at BETWEEN ? AND ?
                """, BigDecimal.class, from, to);
    }

    public BigDecimal badDebtExpense(LocalDateTime from, LocalDateTime to) {
        return jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(ABS(amount)), 0)
                FROM account_postings
                WHERE account_code IN ('6500', 'BAD_DEBT_EXPENSE')
                  AND occurred_at BETWEEN ? AND ?
                """, BigDecimal.class, from, to);
    }

    public List<AnalyticsDashboardResponse.TopPackage> topPackages(LocalDateTime from, LocalDateTime to) {
        List<PackageRevenueRow> rows = jdbcTemplate.query("""
                SELECT pkg.id::text AS package_id,
                       pkg.name AS package_name,
                       COALESCE(SUM(pay.amount), 0) AS revenue_30d,
                       COUNT(DISTINCT CASE WHEN sub.created_at BETWEEN ? AND ? THEN sub.id END) AS new_subs_30d
                FROM pppoe_packages pkg
                JOIN pppoe_subscriptions sub ON sub.package_id = pkg.id
                JOIN pppoe_payments pay ON pay.subscription_id = sub.id
                WHERE pay.status = 'COMPLETED'
                  AND pay.created_at BETWEEN ? AND ?
                GROUP BY pkg.id, pkg.name
                ORDER BY COALESCE(SUM(pay.amount), 0) DESC, pkg.name ASC
                LIMIT 10
                """, (rs, rowNum) -> new PackageRevenueRow(
                rs.getString("package_id"),
                rs.getString("package_name"),
                rs.getBigDecimal("revenue_30d"),
                rs.getLong("new_subs_30d")
        ), from, to, from, to);
        BigDecimal total = rows.stream()
                .map(PackageRevenueRow::revenue30d)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return rows.stream()
                .map(row -> AnalyticsDashboardResponse.TopPackage.builder()
                        .packageId(row.packageId())
                        .packageName(row.packageName())
                        .revenue30d(scale(row.revenue30d()))
                        .newSubs30d(row.newSubs30d())
                        .sharePct(RevenueShareMath.sharePercent(row.revenue30d(), total))
                        .build())
                .toList();
    }

    public List<AnalyticsDashboardResponse.RevenueMixItem> revenueMix(LocalDateTime from, LocalDateTime to) {
        List<RevenueMixRow> rows = jdbcTemplate.query("""
                SELECT CASE
                         WHEN account_code IN ('4100', 'PPPOE_REVENUE') THEN 'pppoe'
                         WHEN account_code IN ('4200', 'HOTSPOT_REVENUE') THEN 'hotspot'
                         WHEN account_code = '4130' THEN 'mpesa_bundled'
                         WHEN UPPER(COALESCE(service_type, '')) = 'TV' THEN 'tv_revenue'
                         ELSE 'other_revenue'
                       END AS bucket,
                       CASE
                         WHEN account_code IN ('4100', 'PPPOE_REVENUE') THEN '4100'
                         WHEN account_code IN ('4200', 'HOTSPOT_REVENUE') THEN '4200'
                         WHEN account_code = '4130' THEN '4130'
                         WHEN UPPER(COALESCE(service_type, '')) = 'TV' THEN 'TV'
                         ELSE 'OTHER'
                       END AS code,
                       COALESCE(SUM(ABS(amount)), 0) AS total_amount
                FROM account_postings
                WHERE (account_code LIKE '4%' OR account_code IN ('HOTSPOT_REVENUE', 'PPPOE_REVENUE'))
                  AND occurred_at BETWEEN ? AND ?
                GROUP BY bucket, code
                ORDER BY total_amount DESC
                """, (rs, rowNum) -> new RevenueMixRow(
                rs.getString("code"),
                rs.getString("bucket"),
                rs.getBigDecimal("total_amount")
        ), from, to);
        BigDecimal total = rows.stream()
                .map(RevenueMixRow::totalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return rows.stream()
                .map(row -> AnalyticsDashboardResponse.RevenueMixItem.builder()
                        .code(row.code())
                        .bucket(row.bucket())
                        .totalAmount(scale(row.totalAmount()))
                        .sharePct(RevenueShareMath.sharePercent(row.totalAmount(), total))
                        .build())
                .toList();
    }

    public List<AnalyticsDashboardResponse.PaymentMethodMixItem> paymentMethodsMix(LocalDateTime from, LocalDateTime to) {
        List<PaymentMethodRow> rows = jdbcTemplate.query("""
                SELECT CASE
                         WHEN LOWER(COALESCE(payment_channel, '')) IN ('m-pesa', 'mpesa', 'm_pesa') THEN 'M-Pesa'
                         WHEN LOWER(COALESCE(payment_channel, '')) = 'cash' THEN 'Cash'
                         WHEN LOWER(COALESCE(payment_channel, '')) = 'bank' THEN 'Bank'
                         ELSE 'Other'
                       END AS method,
                       COUNT(*) AS payment_count,
                       COALESCE(SUM(amount), 0) AS total_amount
                FROM pppoe_payments
                WHERE status = 'COMPLETED'
                  AND created_at BETWEEN ? AND ?
                GROUP BY method
                ORDER BY total_amount DESC
                """, (rs, rowNum) -> new PaymentMethodRow(
                rs.getString("method"),
                rs.getLong("payment_count"),
                rs.getBigDecimal("total_amount")
        ), from, to);
        BigDecimal total = rows.stream()
                .map(PaymentMethodRow::totalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return rows.stream()
                .map(row -> AnalyticsDashboardResponse.PaymentMethodMixItem.builder()
                        .method(row.method())
                        .count(row.count())
                        .totalAmount(scale(row.totalAmount()))
                        .sharePct(RevenueShareMath.sharePercent(row.totalAmount(), total))
                        .build())
                .toList();
    }

    public List<AnalyticsDashboardResponse.RouterPerformanceItem> routerPerformance() {
        return jdbcTemplate.query("""
                WITH latest_snapshot AS (
                    SELECT DISTINCT ON (router_id)
                           router_id, cpu_usage, total_memory, free_memory, active_pppoe_sessions,
                           active_hotspot_sessions, latency_ms, created_at
                    FROM router_health_snapshots
                    ORDER BY router_id, created_at DESC
                )
                SELECT nd.name AS router_name,
                       COALESCE(s.active_pppoe_sessions, 0) + COALESCE(s.active_hotspot_sessions, 0) AS active_sessions,
                       COALESCE(s.cpu_usage, 0) AS cpu_usage,
                       COALESCE(s.free_memory, 0) AS free_memory,
                       COALESCE(s.total_memory, 0) AS total_memory,
                       COALESCE(s.latency_ms, 0) AS latency_ms,
                       s.created_at AS snapshot_at
                FROM network_device nd
                LEFT JOIN latest_snapshot s ON s.router_id = nd.id
                ORDER BY nd.name ASC
                LIMIT 50
                """, (rs, rowNum) -> {
            Integer cpuUsage = rs.getInt("cpu_usage");
            long freeMemory = rs.getLong("free_memory");
            long totalMemory = rs.getLong("total_memory");
            Integer latencyMs = rs.getInt("latency_ms");
            Timestamp snapshot = rs.getTimestamp("snapshot_at");
            return AnalyticsDashboardResponse.RouterPerformanceItem.builder()
                    .routerName(rs.getString("router_name"))
                    .activeSessions(rs.getInt("active_sessions"))
                    .dataTransferredGb(BigDecimal.ZERO.setScale(2))
                    .healthScore(RevenueShareMath.healthScore(cpuUsage, freeMemory, totalMemory, latencyMs))
                    .latencyMs(latencyMs)
                    .cpuUsage(cpuUsage)
                    .freeMemory(freeMemory)
                    .totalMemory(totalMemory)
                    .snapshotAt(snapshot == null ? null : snapshot.toLocalDateTime())
                    .build();
        });
    }

    private BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private record PackageRevenueRow(String packageId, String packageName, BigDecimal revenue30d, Long newSubs30d) {
    }

    private record RevenueMixRow(String code, String bucket, BigDecimal totalAmount) {
    }

    private record PaymentMethodRow(String method, Long count, BigDecimal totalAmount) {
    }
}
