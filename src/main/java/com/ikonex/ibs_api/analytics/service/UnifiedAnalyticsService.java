package com.ikonex.ibs_api.analytics.service;

import com.ikonex.ibs_api.analytics.dto.AdminDashboardResponse;
import com.ikonex.ibs_api.analytics.dto.AnalyticsDashboardResponse;
import com.ikonex.ibs_api.analytics.repository.DashboardMetricsRepository;
import com.ikonex.ibs_api.analytics.repository.UnifiedAnalyticsRepository;
import com.ikonex.ibs_api.analytics.util.RevenueShareMath;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.provisioning.dto.NasRouterRow;
import com.ikonex.ibs_api.provisioning.service.NasRouterService;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * GET /api/v1/analytics/unified (BACKEND_API_CONCERNS #5, #6, #21). Tenant-scoped;
 * every money value is ledger- or payment-sourced and returned as a decimal string.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UnifiedAnalyticsService {

    static final int WINDOW_DAYS = 30;
    private static final BigDecimal BYTES_PER_GB = BigDecimal.valueOf(1_000_000_000L);

    private final ScopedQueryService scopedQueryService;
    private final DashboardMetricsRepository metrics;
    private final UnifiedAnalyticsRepository repository;
    private final NasRouterService nasRouterService;

    public AnalyticsDashboardResponse getDashboard() {
        return getDashboard(null);
    }

    /**
     * No surrounding transaction on purpose: in PostgreSQL one failed statement aborts
     * the transaction, so optional measures run independently and degrade to null +
     * unavailableMetrics SOURCE_ERROR. A ledger/payment failure is fatal (503).
     */
    public AnalyticsDashboardResponse getDashboard(String companyId) {
        String scope = scopedQueryService.resolveRequestedCompanyScope(companyId == null || companyId.isBlank() ? null : companyId);
        LocalDate today = BusinessTime.nowEat().toLocalDate();
        LocalDate start = today.minusDays(WINDOW_DAYS - 1L);
        LocalDate previousEnd = start.minusDays(1);
        LocalDate previousStart = previousEnd.minusDays(WINDOW_DAYS - 1L);
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = today.plusDays(1).atStartOfDay();
        List<AdminDashboardResponse.UnavailableMetric> unavailable = new ArrayList<>();

        DashboardMetricsRepository.LedgerTotals ledger = metrics.ledgerTotals(scope, from, to);
        DashboardMetricsRepository.PaymentTotals payments = metrics.paymentTotals(scope, from, to);
        List<AnalyticsDashboardResponse.TopPackage> topPackages =
                optional("topPackages", unavailable, () -> repository.topPackages(scope, from, to), List.of());
        Long subscribers = optional("kpis.subscriberCount", unavailable, () -> repository.countSubscribers(scope), null);
        Long activeSubscriptions = optional("kpis.activeSubscriptionCount", unavailable,
                () -> repository.countActiveSubscriptions(scope), null);
        BigDecimal uncollected = optional("kpis.uncollectedInvoices30d", unavailable,
                () -> repository.uncollectedInvoices(scope, from, to), null);
        BigDecimal churn = optional("kpis.churnRate30d", unavailable, () -> metrics.churnRatePercent(scope, start, today), null);
        BigDecimal avgDaysToPay = optional("kpis.avgDaysToPay", unavailable, () -> repository.averageDaysToPay(scope, from, to), null);
        BigDecimal avgSession = optional("kpis.avgSessionDurationMinutes30d", unavailable,
                () -> metrics.averageSessionMinutes(scope, from, to), null);
        if (churn == null && notListed(unavailable, "kpis.churnRate30d")) {
            unavailable.add(metric("kpis.churnRate30d", "NO_ACTIVE_ACCOUNTS_AT_WINDOW_START"));
        }
        if (avgDaysToPay == null && notListed(unavailable, "kpis.avgDaysToPay")) {
            unavailable.add(metric("kpis.avgDaysToPay", "NO_PAID_INVOICES_IN_WINDOW"));
        }
        if (avgSession == null && notListed(unavailable, "kpis.avgSessionDurationMinutes30d")) {
            unavailable.add(metric("kpis.avgSessionDurationMinutes30d", "NO_SESSIONS_ENDED_IN_WINDOW"));
        }

        BigDecimal revenue = ledger.revenue();
        BigDecimal profit = revenue.subtract(ledger.expenses()).setScale(2, RoundingMode.HALF_UP);
        List<AnalyticsDashboardResponse.RouterPerformanceItem> routerPerformance = optional("routerPerformance", unavailable,
                () -> routerPerformance(nasRouterService.listNasRoutersForScope(scope).getRows(),
                        repository.revenueByDevice(scope, from, to), repository.radiusBytesByNas(from, to), revenue),
                List.of());
        BigDecimal attributed = routerPerformance.stream()
                .map(AnalyticsDashboardResponse.RouterPerformanceItem::getRevenueAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return AnalyticsDashboardResponse.builder()
                .dataStatus(unavailable.stream().anyMatch(m -> AdminDashboardService.SOURCE_ERROR.equals(m.getReason()))
                        ? "PARTIAL" : "COMPLETE")
                .unavailableMetrics(unavailable)
                .generatedAt(Instant.now())
                .companyId(scope)
                .period(AnalyticsDashboardResponse.Period.builder()
                        .from(start).to(today)
                        .previousFrom(previousStart).previousTo(previousEnd)
                        .timezone(AdminDashboardService.TIMEZONE)
                        .currency(AdminDashboardService.CURRENCY)
                        .build())
                .kpis(AnalyticsDashboardResponse.Kpis.builder()
                        .revenue30d(revenue)
                        .profit30d(profit)
                        .marginPct(RevenueShareMath.sharePercent(profit, revenue))
                        .subscriberCount(subscribers)
                        .activeSubscriptionCount(activeSubscriptions)
                        .churnRate30d(churn)
                        .topPackageName(topPackages.isEmpty() ? null : topPackages.get(0).getPackageName())
                        .arpu30d(subscribers == null || subscribers == 0 ? null
                                : revenue.divide(BigDecimal.valueOf(subscribers), 2, RoundingMode.HALF_UP))
                        .avgDaysToPay(avgDaysToPay)
                        .uncollectedInvoices30d(uncollected)
                        .badDebtExpense30d(ledger.badDebt())
                        .avgSessionDurationMinutes30d(avgSession)
                        .build())
                .paymentsTrend(paymentsTrend(metrics.ledgerRevenueDaily(scope, start, today),
                        metrics.ledgerRevenueDaily(scope, previousStart, previousEnd)))
                .paymentsVsExpenses(paymentsVsExpenses(scope, today))
                .topPackages(topPackages)
                .topCustomers(optional("topCustomers", unavailable, () -> repository.topCustomers(scope, from, to), List.of()))
                .revenueMix(revenueMix(ledger))
                .paymentMethodsMix(paymentMethods(payments))
                .routerPerformance(routerPerformance)
                .unattributedRevenue(notListed(unavailable, "routerPerformance")
                        ? revenue.subtract(attributed).setScale(2, RoundingMode.HALF_UP) : null)
                .build();
    }

    static AnalyticsDashboardResponse.PaymentsTrend paymentsTrend(List<DashboardMetricsRepository.DailyAmount> current,
                                                                  List<DashboardMetricsRepository.DailyAmount> previous) {
        List<AnalyticsDashboardResponse.PaymentTrendPoint> points = new ArrayList<>();
        BigDecimal currentTotal = BigDecimal.ZERO.setScale(2);
        BigDecimal previousTotal = BigDecimal.ZERO.setScale(2);
        for (int i = 0; i < current.size(); i++) {
            DashboardMetricsRepository.DailyAmount day = current.get(i);
            DashboardMetricsRepository.DailyAmount prior = i < previous.size() ? previous.get(i) : null;
            BigDecimal priorAmount = prior == null ? BigDecimal.ZERO.setScale(2) : prior.amount();
            currentTotal = currentTotal.add(day.amount());
            previousTotal = previousTotal.add(priorAmount);
            points.add(AnalyticsDashboardResponse.PaymentTrendPoint.builder()
                    .date(day.day())
                    .revenue(day.amount())
                    .currentRevenue(day.amount())
                    .previousDate(prior == null ? day.day().minusDays(WINDOW_DAYS) : prior.day())
                    .previousRevenue(priorAmount)
                    .paymentCount(day.count())
                    .build());
        }
        BigDecimal delta = previousTotal.signum() == 0 ? null
                : currentTotal.subtract(previousTotal).multiply(BigDecimal.valueOf(100))
                .divide(previousTotal.abs(), 2, RoundingMode.HALF_UP);
        return AnalyticsDashboardResponse.PaymentsTrend.builder()
                .unit(AdminDashboardService.CURRENCY)
                .interval("DAY")
                .periodTotal(currentTotal)
                .previousPeriodTotal(previousTotal)
                .deltaPercent(delta)
                .points(points)
                .build();
    }

    private AnalyticsDashboardResponse.PaymentsVsExpenses paymentsVsExpenses(String scope, LocalDate today) {
        LocalDate thisMonth = today.withDayOfMonth(1);
        List<AnalyticsDashboardResponse.PaymentsVsExpensesPoint> points = new ArrayList<>();
        for (int i = 11; i >= 0; i--) {
            LocalDate monthStart = thisMonth.minusMonths(i);
            DashboardMetricsRepository.LedgerTotals month = metrics.ledgerTotals(scope,
                    monthStart.atStartOfDay(), monthStart.plusMonths(1).atStartOfDay());
            points.add(AnalyticsDashboardResponse.PaymentsVsExpensesPoint.builder()
                    .date(monthStart)
                    .revenue(month.revenue())
                    .expense(month.expenses())
                    .profit(month.revenue().subtract(month.expenses()).setScale(2, RoundingMode.HALF_UP))
                    .build());
        }
        return AnalyticsDashboardResponse.PaymentsVsExpenses.builder().interval("MONTH").points(points).build();
    }

    static List<AnalyticsDashboardResponse.RevenueMixItem> revenueMix(DashboardMetricsRepository.LedgerTotals l) {
        List<AnalyticsDashboardResponse.RevenueMixItem> items = new ArrayList<>(List.of(
                mix("4200", "pppoe", l.pppoe(), l.pppoeCount(), l.revenue()),
                mix("4100", "hotspot", l.hotspot(), l.hotspotCount(), l.revenue()),
                mix("4130", "tv_revenue", l.tv(), l.tvCount(), l.revenue()),
                mix("OTHER", "other_revenue", l.other(), l.otherCount(), l.revenue())));
        items.sort((a, b) -> b.getTotalAmount().compareTo(a.getTotalAmount()));
        return items;
    }

    private static AnalyticsDashboardResponse.RevenueMixItem mix(String code, String bucket, BigDecimal amount,
                                                                 long count, BigDecimal total) {
        return AnalyticsDashboardResponse.RevenueMixItem.builder()
                .code(code)
                .bucket(bucket)
                .totalAmount(amount)
                .sharePct(RevenueShareMath.sharePercent(amount, total))
                .count(count)
                .averageAmount(count == 0 ? null : amount.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP))
                .build();
    }

    static List<AnalyticsDashboardResponse.PaymentMethodMixItem> paymentMethods(DashboardMetricsRepository.PaymentTotals p) {
        BigDecimal total = p.collectedAmount();
        List<AnalyticsDashboardResponse.PaymentMethodMixItem> items = new ArrayList<>(List.of(
                method("M-Pesa", p.mpesaCount(), p.mpesaAmount(), total),
                method("Cash", p.cashCount(), p.cashAmount(), total),
                method("Bank", p.bankCount(), p.bankAmount(), total),
                method("Other", p.otherCount(), p.otherAmount(), total)));
        items.removeIf(item -> item.getCount() == 0);
        items.sort((a, b) -> b.getTotalAmount().compareTo(a.getTotalAmount()));
        return items;
    }

    private static AnalyticsDashboardResponse.PaymentMethodMixItem method(String name, long count, BigDecimal amount,
                                                                         BigDecimal total) {
        return AnalyticsDashboardResponse.PaymentMethodMixItem.builder()
                .method(name).count(count).totalAmount(amount)
                .sharePct(RevenueShareMath.sharePercent(amount, total))
                .build();
    }

    static List<AnalyticsDashboardResponse.RouterPerformanceItem> routerPerformance(
            List<NasRouterRow> routers, Map<Long, BigDecimal> revenueByDevice, Map<String, BigDecimal> bytesByNas,
            BigDecimal totalRevenue) {
        return routers.stream()
                .map(row -> {
                    boolean telemetry = row.getSnapshotAt() != null;
                    BigDecimal revenue = row.getDeviceId() == null ? null
                            : revenueByDevice.getOrDefault(row.getDeviceId(), BigDecimal.ZERO.setScale(2));
                    BigDecimal bytes = row.getManagementIp() == null ? null
                            : bytesByNas.getOrDefault(row.getManagementIp(), BigDecimal.ZERO);
                    return AnalyticsDashboardResponse.RouterPerformanceItem.builder()
                            .routerId(row.getRouterId())
                            .deviceId(row.getDeviceId())
                            .routerName(row.getName())
                            .activeSessions(row.getActiveSessions())
                            .dataTransferredGb(bytes == null ? null : bytes.divide(BYTES_PER_GB, 2, RoundingMode.HALF_UP))
                            .healthScore(telemetry ? RevenueShareMath.healthScore(row.getCpuUsage(), row.getFreeMemory(),
                                    row.getTotalMemory(), row.getLatencyMs()) : null)
                            .latencyMs(row.getLatencyMs())
                            .cpuUsage(row.getCpuUsage())
                            .freeMemory(row.getFreeMemory())
                            .totalMemory(row.getTotalMemory())
                            .snapshotAt(row.getSnapshotAt())
                            .telemetryStatus(row.getTelemetryStatus())
                            .telemetrySampledAt(row.getSnapshotAt())
                            .revenueAmount(revenue)
                            .revenueSharePercent(revenue == null ? null : RevenueShareMath.sharePercent(revenue, totalRevenue))
                            .build();
                })
                .toList();
    }

    private static boolean notListed(List<AdminDashboardResponse.UnavailableMetric> unavailable, String metric) {
        return unavailable.stream().noneMatch(m -> m.getMetric().equals(metric));
    }

    private static <T> T optional(String metric, List<AdminDashboardResponse.UnavailableMetric> unavailable,
                                  Supplier<T> query, T fallback) {
        try {
            return query.get();
        } catch (DataAccessException ex) {
            log.error("Unified analytics section {} unavailable requestId={}", metric, RequestIdFilter.currentRequestId(), ex);
            unavailable.add(metric(metric, AdminDashboardService.SOURCE_ERROR));
            return fallback;
        }
    }

    private static AdminDashboardResponse.UnavailableMetric metric(String metric, String reason) {
        return AdminDashboardResponse.UnavailableMetric.builder().metric(metric).reason(reason).build();
    }
}
