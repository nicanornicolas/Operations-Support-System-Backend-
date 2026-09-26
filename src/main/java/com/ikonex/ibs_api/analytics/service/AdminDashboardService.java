package com.ikonex.ibs_api.analytics.service;

import com.ikonex.ibs_api.analytics.dto.AdminDashboardResponse;
import com.ikonex.ibs_api.analytics.repository.DashboardMetricsRepository;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.provisioning.dto.NasRouterKpis;
import com.ikonex.ibs_api.provisioning.dto.NasRouterListResponse;
import com.ikonex.ibs_api.provisioning.dto.NasRouterRow;
import com.ikonex.ibs_api.provisioning.service.NasRouterService;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.session.repository.LiveSessionKpiRow;
import com.ikonex.ibs_api.session.repository.LiveSessionRepository;
import com.ikonex.ibs_api.subscriber.repository.SubscriberHubKpiRow;
import com.ikonex.ibs_api.subscriber.repository.SubscriberHubRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds GET /api/v1/dashboard/admin. Every section reuses the source that owns the
 * number (subscriber hub, NAS routers, live sessions, ledger), so the dashboard can
 * never disagree with the page it links to.
 */
@Service
@RequiredArgsConstructor
public class AdminDashboardService {

    public static final String CURRENCY = "KES";
    public static final String TIMEZONE = "Africa/Nairobi";
    static final String NO_DATA_SOURCE = "NO_DATA_SOURCE";
    static final String NOT_ATTRIBUTABLE_TO_COMPANY = "NOT_ATTRIBUTABLE_TO_COMPANY";
    static final String NOT_DEFINED_BY_LEDGER = "NOT_DEFINED_BY_LEDGER";
    static final String REQUIRES_CATALOG_PRICES = "REQUIRES_CATALOG_PRICES";

    private final ScopedQueryService scopedQueryService;
    private final DashboardMetricsRepository metrics;
    private final SubscriberHubRepository subscriberHubRepository;
    private final NasRouterService nasRouterService;
    private final LiveSessionRepository liveSessionRepository;

    @Transactional(readOnly = true)
    public AdminDashboardResponse getAdminDashboard(String companyId) {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(blank(companyId));
        LocalDateTime now = BusinessTime.nowEat();
        LocalDate today = now.toLocalDate();
        LocalDate weekStart = today.minusDays(6);
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDateTime tomorrow = today.plusDays(1).atStartOfDay();
        List<AdminDashboardResponse.UnavailableMetric> unavailable = new ArrayList<>();

        SubscriberHubKpiRow subs = subscriberHubRepository.kpis(scope, null, today);
        NasRouterListResponse routers = nasRouterService.listNasRoutersForScope(scope);
        LiveSessionKpiRow sessions = liveSessionRepository.getLiveSessionKpis(scope, null);
        DashboardMetricsRepository.LedgerTotals month = metrics.ledgerTotals(scope, monthStart.atStartOfDay(), tomorrow);
        BigDecimal daily = metrics.ledgerTotals(scope, today.atStartOfDay(), tomorrow).revenue();
        BigDecimal weekly = metrics.ledgerTotals(scope, weekStart.atStartOfDay(), tomorrow).revenue();
        DashboardMetricsRepository.PaymentTotals payments = metrics.paymentTotals(scope, monthStart.atStartOfDay(), tomorrow);
        BigDecimal[] invoices = metrics.invoiceExpectedAndOutstanding(scope, monthStart, today);
        DashboardMetricsRepository.AlertCounts alertCounts =
                metrics.alertCounts(scope, monthStart.atStartOfDay(), tomorrow, now);
        long[] packageCounts = metrics.packageCounts(scope);

        unavailable(unavailable, "revenue.active", NOT_DEFINED_BY_LEDGER);
        unavailable(unavailable, "revenue.inactive", NOT_DEFINED_BY_LEDGER);
        unavailable(unavailable, "revenue.suspendedRevenueLoss", REQUIRES_CATALOG_PRICES);
        unavailable(unavailable, "alerts.networkCongestion", NO_DATA_SOURCE);
        unavailable(unavailable, "alerts.fraudAlerts", NO_DATA_SOURCE);
        unavailable(unavailable, "alerts.bandwidthAlerts", NO_DATA_SOURCE);
        unavailable(unavailable, "operations.currentBandwidthMbps", NO_DATA_SOURCE);
        unavailable(unavailable, "operations.peakBandwidthMbps", NO_DATA_SOURCE);
        unavailable(unavailable, "operations.uptimePercentage", NO_DATA_SOURCE);
        if (alertCounts.failedPaymentCallbacks() == null) {
            unavailable(unavailable, "alerts.failedPaymentCallbacks", NOT_ATTRIBUTABLE_TO_COMPANY);
        }
        BigDecimal churn = metrics.churnRatePercent(scope, today.minusDays(30), today);
        if (churn == null) {
            unavailable(unavailable, "operations.churnRate", "NO_ACTIVE_ACCOUNTS_AT_WINDOW_START");
        }

        NasRouterKpis routerKpis = routers.getKpis();
        List<DashboardMetricsRepository.MonthlyTrend> trend = metrics.monthlyTrend(scope, monthStart, 12);

        return AdminDashboardResponse.builder()
                .dataStatus(unavailable.isEmpty() ? "COMPLETE" : "PARTIAL")
                .unavailableMetrics(unavailable)
                .generatedAt(Instant.now())
                .companyId(scope)
                .period(AdminDashboardResponse.Period.builder()
                        .from(monthStart)
                        .to(today)
                        .timezone(TIMEZONE)
                        .currency(CURRENCY)
                        .daily(window(today, today))
                        .weekly(window(weekStart, today))
                        .monthly(window(monthStart, today))
                        .build())
                .customers(AdminDashboardResponse.Customers.builder()
                        .total(subs.allUsers())
                        .active(subs.active() + subs.grace())
                        .inactive(subs.expired() + subs.suspended())
                        .pppoe(metrics.pppoeSubscriberCount(scope))
                        .build())
                .packages(AdminDashboardResponse.Packages.builder()
                        .total(packageCounts[0])
                        .active(packageCounts[1])
                        .inactive(packageCounts[0] - packageCounts[1])
                        .build())
                .devices(AdminDashboardResponse.Devices.builder()
                        .total(routerKpis.getTotalCount())
                        .online(routerKpis.getOnlineCount())
                        .offline(routerKpis.getOfflineCount())
                        .healthyRouters(routerKpis.getHealthyCount())
                        .degraded(routerKpis.getDegradedCount())
                        .notProvisioned(routerKpis.getNotProvisionedCount())
                        .build())
                .revenue(AdminDashboardResponse.Revenue.builder()
                        .daily(daily)
                        .weekly(weekly)
                        .monthly(month.revenue())
                        .expected(invoices[0])
                        .collected(payments.collectedAmount())
                        .outstanding(invoices[1])
                        .failedPayments(payments.failedCount())
                        .hotspot(month.hotspot())
                        .pppoe(month.pppoe())
                        .tv(month.tv())
                        .currency(CURRENCY)
                        .build())
                .alerts(AdminDashboardResponse.Alerts.builder()
                        .offlineRouters(routerKpis.getOfflineCount())
                        .highCpuRouters(countRouters(routers.getRows(), true))
                        .highMemoryRouters(countRouters(routers.getRows(), false))
                        .expiringCustomers(subs.expiringIn7Days())
                        .expiredAccounts(subs.expired())
                        .failedPppoeSessions(alertCounts.failedPppoeSessions())
                        .failedHotspotSessions(alertCounts.failedHotspotSessions())
                        .slaBreaches(alertCounts.slaBreaches())
                        .failedPaymentCallbacks(alertCounts.failedPaymentCallbacks())
                        .smsFailures(alertCounts.smsFailures())
                        .build())
                .operations(AdminDashboardResponse.Operations.builder()
                        .activePppoeSessions(sessions == null ? 0 : sessions.pppoeCount())
                        .activeHotspotSessions(sessions == null ? 0 : sessions.hotspotCount())
                        .churnRate(churn)
                        .supportTickets(alertCounts.openTickets())
                        .build())
                .revenueTrend(trend.stream()
                        .map(point -> AdminDashboardResponse.RevenueTrendPoint.builder()
                                .period(point.monthStart().toString().substring(0, 7))
                                .revenue(point.revenue())
                                .collected(point.collected())
                                .build())
                        .toList())
                .subscriberGrowth(trend.stream()
                        .map(point -> AdminDashboardResponse.SubscriberGrowthPoint.builder()
                                .period(point.monthStart().toString().substring(0, 7))
                                .subscriberCount(point.subscribersAtMonthEnd())
                                .build())
                        .toList())
                .build();
    }

    /** Routers whose latest telemetry crosses the CPU (>= 85%) or memory (>= 90%) threshold. */
    static long countRouters(List<NasRouterRow> rows, boolean cpu) {
        return rows.stream()
                .filter(row -> row.getSnapshotAt() != null)
                .filter(row -> {
                    if (cpu) {
                        return row.getCpuUsage() != null && row.getCpuUsage() >= 85;
                    }
                    Long total = row.getTotalMemory();
                    Long free = row.getFreeMemory();
                    return total != null && total > 0 && free != null
                            && (total - Math.max(0L, free)) * 100.0 / total >= 90.0;
                })
                .count();
    }

    private static AdminDashboardResponse.Window window(LocalDate from, LocalDate to) {
        return AdminDashboardResponse.Window.builder().from(from).to(to).build();
    }

    private static void unavailable(List<AdminDashboardResponse.UnavailableMetric> list, String metric, String reason) {
        list.add(AdminDashboardResponse.UnavailableMetric.builder().metric(metric).reason(reason).build());
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
