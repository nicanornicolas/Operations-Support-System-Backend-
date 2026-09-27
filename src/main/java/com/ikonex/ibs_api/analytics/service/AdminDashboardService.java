package com.ikonex.ibs_api.analytics.service;

import com.ikonex.ibs_api.analytics.dto.AdminDashboardResponse;
import com.ikonex.ibs_api.analytics.repository.DashboardMetricsRepository;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Builds GET /api/v1/dashboard/admin. Every section reuses the source that owns the
 * number (subscriber hub, NAS routers, live sessions, ledger), so the dashboard can
 * never disagree with the page it links to.
 * <p>
 * Sections are isolated: there is deliberately no surrounding transaction (in
 * PostgreSQL one failed statement aborts the whole transaction), so each query runs
 * on its own. A section whose source fails is returned as null and listed in
 * unavailableMetrics with reason SOURCE_ERROR; the rest of the dashboard still loads.
 * Only when every core section fails does the endpoint answer 503.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminDashboardService {

    public static final String CURRENCY = "KES";
    public static final String TIMEZONE = "Africa/Nairobi";
    static final String NO_DATA_SOURCE = "NO_DATA_SOURCE";
    static final String NOT_ATTRIBUTABLE_TO_COMPANY = "NOT_ATTRIBUTABLE_TO_COMPANY";
    static final String NOT_DEFINED_BY_LEDGER = "NOT_DEFINED_BY_LEDGER";
    static final String REQUIRES_CATALOG_PRICES = "REQUIRES_CATALOG_PRICES";
    static final String SOURCE_ERROR = "SOURCE_ERROR";

    private final ScopedQueryService scopedQueryService;
    private final DashboardMetricsRepository metrics;
    private final SubscriberHubRepository subscriberHubRepository;
    private final NasRouterService nasRouterService;
    private final LiveSessionRepository liveSessionRepository;

    public AdminDashboardResponse getAdminDashboard(String companyId) {
        String scope = scopedQueryService.resolveRequestedCompanyScope(blank(companyId));
        LocalDateTime now = BusinessTime.nowEat();
        LocalDate today = now.toLocalDate();
        LocalDate weekStart = today.minusDays(6);
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDateTime tomorrow = today.plusDays(1).atStartOfDay();
        List<AdminDashboardResponse.UnavailableMetric> unavailable = new ArrayList<>();

        SubscriberHubKpiRow subs = section("customers", unavailable, () -> subscriberHubRepository.kpis(scope, null, today));
        NasRouterListResponse routers = section("devices", unavailable, () -> nasRouterService.listNasRoutersForScope(scope));
        LiveSessionKpiRow sessions = section("operations.activeSessions", unavailable,
                () -> liveSessionRepository.getLiveSessionKpis(scope, null));
        DashboardMetricsRepository.LedgerTotals month = section("revenue", unavailable,
                () -> metrics.ledgerTotals(scope, monthStart.atStartOfDay(), tomorrow));
        BigDecimal daily = month == null ? null
                : section("revenue.daily", unavailable, () -> metrics.ledgerTotals(scope, today.atStartOfDay(), tomorrow).revenue());
        BigDecimal weekly = month == null ? null
                : section("revenue.weekly", unavailable, () -> metrics.ledgerTotals(scope, weekStart.atStartOfDay(), tomorrow).revenue());
        DashboardMetricsRepository.PaymentTotals payments = section("revenue.collected", unavailable,
                () -> metrics.paymentTotals(scope, monthStart.atStartOfDay(), tomorrow));
        BigDecimal[] invoices = section("revenue.expected", unavailable,
                () -> metrics.invoiceExpectedAndOutstanding(scope, monthStart, today));
        DashboardMetricsRepository.AlertCounts alertCounts = section("alerts", unavailable,
                () -> metrics.alertCounts(scope, monthStart.atStartOfDay(), tomorrow, now));
        long[] packageCounts = section("packages", unavailable, () -> metrics.packageCounts(scope));
        Long pppoeSubscribers = section("customers.pppoe", unavailable, () -> metrics.pppoeSubscriberCount(scope));
        BigDecimal churn = section("operations.churnRate", unavailable,
                () -> metrics.churnRatePercent(scope, today.minusDays(30), today));
        List<DashboardMetricsRepository.MonthlyTrend> trend = section("revenueTrend", unavailable,
                () -> metrics.monthlyTrend(scope, monthStart, 12));

        if (subs == null && routers == null && month == null && payments == null) {
            throw new DataAccessResourceFailureException("Every admin dashboard data source failed");
        }

        unavailable(unavailable, "revenue.active", NOT_DEFINED_BY_LEDGER);
        unavailable(unavailable, "revenue.inactive", NOT_DEFINED_BY_LEDGER);
        unavailable(unavailable, "revenue.suspendedRevenueLoss", REQUIRES_CATALOG_PRICES);
        unavailable(unavailable, "alerts.networkCongestion", NO_DATA_SOURCE);
        unavailable(unavailable, "alerts.fraudAlerts", NO_DATA_SOURCE);
        unavailable(unavailable, "alerts.bandwidthAlerts", NO_DATA_SOURCE);
        unavailable(unavailable, "operations.currentBandwidthMbps", NO_DATA_SOURCE);
        unavailable(unavailable, "operations.peakBandwidthMbps", NO_DATA_SOURCE);
        unavailable(unavailable, "operations.uptimePercentage", NO_DATA_SOURCE);
        if (alertCounts != null && alertCounts.failedPaymentCallbacks() == null) {
            unavailable(unavailable, "alerts.failedPaymentCallbacks", NOT_ATTRIBUTABLE_TO_COMPANY);
        }
        if (churn == null && notListed(unavailable, "operations.churnRate")) {
            unavailable(unavailable, "operations.churnRate", "NO_ACTIVE_ACCOUNTS_AT_WINDOW_START");
        }
        // Values derived from a failed source are null too, and listed under their own name.
        if (routers == null) {
            unavailable(unavailable, "alerts.offlineRouters", SOURCE_ERROR);
            unavailable(unavailable, "alerts.highCpuRouters", SOURCE_ERROR);
            unavailable(unavailable, "alerts.highMemoryRouters", SOURCE_ERROR);
        }
        if (subs == null) {
            unavailable(unavailable, "alerts.expiringCustomers", SOURCE_ERROR);
            unavailable(unavailable, "alerts.expiredAccounts", SOURCE_ERROR);
        }
        if (payments == null) {
            unavailable(unavailable, "revenue.failedPayments", SOURCE_ERROR);
        }
        if (alertCounts == null) {
            unavailable(unavailable, "operations.supportTickets", SOURCE_ERROR);
        }
        if (sessions == null) {
            unavailable(unavailable, "operations.activePppoeSessions", SOURCE_ERROR);
            unavailable(unavailable, "operations.activeHotspotSessions", SOURCE_ERROR);
        }
        boolean sourceFailed = unavailable.stream().anyMatch(m -> SOURCE_ERROR.equals(m.getReason()));

        NasRouterKpis routerKpis = routers == null ? null : routers.getKpis();

        return AdminDashboardResponse.builder()
                .dataStatus(sourceFailed ? "PARTIAL" : "COMPLETE")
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
                .customers(subs == null ? null : AdminDashboardResponse.Customers.builder()
                        .total(subs.allUsers())
                        .active(subs.active() + subs.grace())
                        .inactive(subs.expired() + subs.suspended())
                        .pppoe(pppoeSubscribers)
                        .build())
                .packages(packageCounts == null ? null : AdminDashboardResponse.Packages.builder()
                        .total(packageCounts[0])
                        .active(packageCounts[1])
                        .inactive(packageCounts[0] - packageCounts[1])
                        .build())
                .devices(routerKpis == null ? null : AdminDashboardResponse.Devices.builder()
                        .total(routerKpis.getTotalCount())
                        .online(routerKpis.getOnlineCount())
                        .offline(routerKpis.getOfflineCount())
                        .healthyRouters(routerKpis.getHealthyCount())
                        .degraded(routerKpis.getDegradedCount())
                        .notProvisioned(routerKpis.getNotProvisionedCount())
                        .build())
                .revenue(month == null ? null : AdminDashboardResponse.Revenue.builder()
                        .daily(daily)
                        .weekly(weekly)
                        .monthly(month.revenue())
                        .expected(invoices == null ? null : invoices[0])
                        .collected(payments == null ? null : payments.collectedAmount())
                        .outstanding(invoices == null ? null : invoices[1])
                        .failedPayments(payments == null ? null : payments.failedCount())
                        .hotspot(month.hotspot())
                        .pppoe(month.pppoe())
                        .tv(month.tv())
                        .currency(CURRENCY)
                        .build())
                .alerts(alertCounts == null ? null : AdminDashboardResponse.Alerts.builder()
                        .offlineRouters(routerKpis == null ? null : routerKpis.getOfflineCount())
                        .highCpuRouters(routers == null ? null : (Long) countRouters(routers.getRows(), true))
                        .highMemoryRouters(routers == null ? null : (Long) countRouters(routers.getRows(), false))
                        .expiringCustomers(subs == null ? null : (Long) subs.expiringIn7Days())
                        .expiredAccounts(subs == null ? null : (Long) subs.expired())
                        .failedPppoeSessions(alertCounts.failedPppoeSessions())
                        .failedHotspotSessions(alertCounts.failedHotspotSessions())
                        .slaBreaches(alertCounts.slaBreaches())
                        .failedPaymentCallbacks(alertCounts.failedPaymentCallbacks())
                        .smsFailures(alertCounts.smsFailures())
                        .build())
                .operations(AdminDashboardResponse.Operations.builder()
                        .activePppoeSessions(sessions == null ? null : (Long) sessions.pppoeCount())
                        .activeHotspotSessions(sessions == null ? null : (Long) sessions.hotspotCount())
                        .churnRate(churn)
                        .supportTickets(alertCounts == null ? null : (Long) alertCounts.openTickets())
                        .build())
                .revenueTrend(trend == null ? null : trend.stream()
                        .map(point -> AdminDashboardResponse.RevenueTrendPoint.builder()
                                .period(point.monthStart().toString().substring(0, 7))
                                .revenue(point.revenue())
                                .collected(point.collected())
                                .build())
                        .toList())
                .subscriberGrowth(trend == null ? null : trend.stream()
                        .map(point -> AdminDashboardResponse.SubscriberGrowthPoint.builder()
                                .period(point.monthStart().toString().substring(0, 7))
                                .subscriberCount(point.subscribersAtMonthEnd())
                                .build())
                        .toList())
                .build();
    }

    /**
     * Runs one section's query. On a data-source failure logs it with the request id,
     * records {@code metric: SOURCE_ERROR} and returns null instead of failing the page.
     */
    private <T> T section(String metric, List<AdminDashboardResponse.UnavailableMetric> unavailable, Supplier<T> query) {
        try {
            return query.get();
        } catch (DataAccessException ex) {
            log.error("Admin dashboard section {} unavailable requestId={}", metric, RequestIdFilter.currentRequestId(), ex);
            unavailable(unavailable, metric, SOURCE_ERROR);
            return null;
        }
    }

    /**
     * Routers whose latest LIVE telemetry crosses the CPU (>= 85%) or memory (>= 90%)
     * threshold. Stale snapshots are not current evidence and are not counted.
     */
    static long countRouters(List<NasRouterRow> rows, boolean cpu) {
        return rows.stream()
                .filter(row -> "LIVE".equals(row.getTelemetryStatus()))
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

    private static boolean notListed(List<AdminDashboardResponse.UnavailableMetric> list, String metric) {
        return list.stream().noneMatch(m -> m.getMetric().equals(metric));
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
