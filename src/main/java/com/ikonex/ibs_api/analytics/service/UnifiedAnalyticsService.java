package com.ikonex.ibs_api.analytics.service;

import com.ikonex.ibs_api.analytics.dto.AnalyticsDashboardResponse;
import com.ikonex.ibs_api.analytics.dto.PaymentAnalyticsSummary;
import com.ikonex.ibs_api.analytics.dto.PaymentTrendItem;
import com.ikonex.ibs_api.analytics.dto.ProfitAndLossResponse;
import com.ikonex.ibs_api.analytics.dto.ProfitAndLossTrendItem;
import com.ikonex.ibs_api.analytics.repository.UnifiedAnalyticsRepository;
import com.ikonex.ibs_api.analytics.util.RevenueShareMath;
import com.ikonex.ibs_api.common.util.BusinessTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class UnifiedAnalyticsService {

    private final AnalyticsService analyticsService;
    private final UnifiedAnalyticsRepository repository;

    @Transactional(readOnly = true)
    public AnalyticsDashboardResponse getDashboard() {
        LocalDate endDate = BusinessTime.nowEat().toLocalDate();
        LocalDate startDate = endDate.minusDays(29);
        LocalDateTime from = startDate.atStartOfDay();
        LocalDateTime to = endDate.atTime(LocalTime.MAX);

        PaymentAnalyticsSummary paymentSummary = analyticsService.getPaymentsSummary(startDate, endDate);
        ProfitAndLossResponse pnl = analyticsService.getProfitAndLoss(startDate, endDate);
        List<AnalyticsDashboardResponse.TopPackage> topPackages = repository.topPackages(from, to);
        long subscriberCount = repository.countSubscribers();

        return AnalyticsDashboardResponse.builder()
                .kpis(buildKpis(paymentSummary, pnl, topPackages, subscriberCount, from, to))
                .paymentsTrend(AnalyticsDashboardResponse.PaymentsTrend.builder()
                        .points(mapPaymentTrend(analyticsService.getPaymentsTrend(startDate, endDate, "daily")))
                        .build())
                .paymentsVsExpenses(AnalyticsDashboardResponse.PaymentsVsExpenses.builder()
                        .points(mapProfitTrend(analyticsService.getProfitAndLossTrend(endDate.getYear(), "monthly")))
                        .build())
                .topPackages(topPackages)
                .topCustomers(mapTopCustomers(analyticsService.getTopCustomersByPayment(startDate, endDate, 10)))
                .revenueMix(repository.revenueMix(from, to))
                .paymentMethodsMix(repository.paymentMethodsMix(from, to))
                .routerPerformance(repository.routerPerformance())
                .build();
    }

    private AnalyticsDashboardResponse.Kpis buildKpis(PaymentAnalyticsSummary paymentSummary,
                                                      ProfitAndLossResponse pnl,
                                                      List<AnalyticsDashboardResponse.TopPackage> topPackages,
                                                      long subscriberCount,
                                                      LocalDateTime from,
                                                      LocalDateTime to) {
        BigDecimal revenue = scale(paymentSummary.getTotalRevenue());
        BigDecimal profit = scale(pnl.getNetProfitLoss());
        return AnalyticsDashboardResponse.Kpis.builder()
                .revenue30d(revenue)
                .profit30d(profit)
                .marginPct(RevenueShareMath.sharePercent(profit, revenue))
                .subscriberCount(subscriberCount)
                .activeSubscriptionCount(repository.countActiveSubscriptions())
                .churnRate30d(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP))
                .topPackageName(topPackages.isEmpty() ? null : topPackages.get(0).getPackageName())
                .arpu30d(subscriberCount == 0 ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                        : revenue.divide(BigDecimal.valueOf(subscriberCount), 2, RoundingMode.HALF_UP))
                .avgDaysToPay(scale(repository.averageDaysToPay(from, to)))
                .uncollectedInvoices30d(scale(repository.uncollectedInvoices(from, to)))
                .badDebtExpense30d(scale(repository.badDebtExpense(from, to)))
                .build();
    }

    private List<AnalyticsDashboardResponse.PaymentTrendPoint> mapPaymentTrend(List<PaymentTrendItem> trend) {
        return trend.stream()
                .map(point -> AnalyticsDashboardResponse.PaymentTrendPoint.builder()
                        .date(point.getPeriodStart())
                        .revenue(scale(point.getTotalRevenue()))
                        .paymentCount(point.getPaymentCount())
                        .build())
                .toList();
    }

    private List<AnalyticsDashboardResponse.PaymentsVsExpensesPoint> mapProfitTrend(List<ProfitAndLossTrendItem> trend) {
        return trend.stream()
                .map(point -> AnalyticsDashboardResponse.PaymentsVsExpensesPoint.builder()
                        .date(point.getPeriodStart())
                        .revenue(scale(point.getRevenue()))
                        .expense(scale(point.getExpenses()))
                        .profit(scale(point.getNetProfitLoss()))
                        .build())
                .toList();
    }

    private List<AnalyticsDashboardResponse.TopCustomer> mapTopCustomers(
            List<com.ikonex.ibs_api.analytics.dto.TopCustomerPayment> topCustomers) {
        return topCustomers.stream()
                .map(customer -> AnalyticsDashboardResponse.TopCustomer.builder()
                        .customerId(customer.getCustomerId() == null ? null : customer.getCustomerId().toString())
                        .totalPaid(scale(customer.getTotalPaid()))
                        .build())
                .toList();
    }

    private BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
