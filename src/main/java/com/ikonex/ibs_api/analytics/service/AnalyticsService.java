package com.ikonex.ibs_api.analytics.service;

import com.ikonex.ibs_api.analytics.dto.PaymentAnalyticsSummary;
import com.ikonex.ibs_api.analytics.dto.PaymentTrendItem;
import com.ikonex.ibs_api.analytics.dto.ProfitAndLossResponse;
import com.ikonex.ibs_api.analytics.dto.ProfitAndLossTrendItem;
import com.ikonex.ibs_api.analytics.dto.TopCustomerPayment;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import com.ikonex.ibs_api.finance.expense.repository.ExpenseRepository;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private final PppoePaymentRepository pppoePaymentRepository;
    private final TriggerPaymentRepository triggerPaymentRepository;
    private final ExpenseRepository expenseRepository;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;
    private final com.ikonex.ibs_api.platform.tenancy.TenantRegistry tenantRegistry;
    private final AccountPostingRepository accountPostingRepository;

    @Transactional(readOnly = true)
    public PaymentAnalyticsSummary getPaymentsSummary(LocalDate startDate, LocalDate endDate) {
        validateDateRange(startDate, endDate);
        LocalDateTime start = startDate.atStartOfDay();
        LocalDateTime end = endDate.atTime(LocalTime.MAX);

        UUID tenant = callerTenant();
        BigDecimal pppoeRevenue = scale(tenant == null
                ? pppoePaymentRepository.sumAmountByStatusAndCreatedAtBetween(PppoePaymentStatus.COMPLETED, start, end)
                : pppoePaymentRepository.sumAmountForTenant(tenant, PppoePaymentStatus.COMPLETED, start, end));
        BigDecimal triggerRevenue = scale(tenant == null
                ? triggerPaymentRepository.sumSuccessfulRevenueBetween(start, end)
                : triggerPaymentRepository.sumSuccessfulRevenueForTenant(tenant, start, end));
        long pppoeSuccessful = countPppoe(tenant, PppoePaymentStatus.COMPLETED, start, end);
        long pppoeFailed = countPppoe(tenant, PppoePaymentStatus.FAILED, start, end)
                + countPppoe(tenant, PppoePaymentStatus.CANCELLED, start, end);
        long triggerSuccessful = countHotspot(tenant, true, start, end);
        long triggerFailed = countHotspot(tenant, false, start, end);

        long successfulPayments = pppoeSuccessful + triggerSuccessful;
        long failedPayments = pppoeFailed + triggerFailed;
        BigDecimal totalRevenue = pppoeRevenue.add(triggerRevenue).setScale(2, RoundingMode.HALF_UP);
        BigDecimal averagePayment = successfulPayments == 0
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : totalRevenue.divide(BigDecimal.valueOf(successfulPayments), 2, RoundingMode.HALF_UP);

        return PaymentAnalyticsSummary.builder()
                .totalRevenue(totalRevenue)
                .paymentCount(successfulPayments + failedPayments)
                .averagePayment(averagePayment)
                .successfulPayments(successfulPayments)
                .failedPayments(failedPayments)
                .build();
    }

    @Transactional(readOnly = true)
    public List<PaymentTrendItem> getPaymentsTrend(LocalDate startDate, LocalDate endDate, String interval) {
        validateDateRange(startDate, endDate);
        List<PaymentTrendItem> trend = new ArrayList<>();
        LocalDate cursor = startDate;
        while (!cursor.isAfter(endDate)) {
            LocalDate periodEnd = nextPeriodEnd(cursor, endDate, interval);
            PaymentAnalyticsSummary summary = getPaymentsSummary(cursor, periodEnd);
            trend.add(PaymentTrendItem.builder()
                    .periodStart(cursor)
                    .periodEnd(periodEnd)
                    .totalRevenue(summary.getTotalRevenue())
                    .paymentCount(summary.getSuccessfulPayments())
                    .build());
            cursor = periodEnd.plusDays(1);
        }
        return trend;
    }

    @Transactional(readOnly = true)
    public List<TopCustomerPayment> getTopCustomersByPayment(LocalDate startDate, LocalDate endDate, int limit) {
        validateDateRange(startDate, endDate);
        int safeLimit = limit <= 0 ? 10 : Math.min(limit, 100);
        List<TopCustomerPayment> result = new ArrayList<>();
        UUID tenant = callerTenant();
        LocalDateTime start = startDate.atStartOfDay();
        LocalDateTime end = endDate.atTime(LocalTime.MAX);
        for (Object[] row : tenant == null
                ? pppoePaymentRepository.findTopCustomersByCompletedPayments(start, end, PageRequest.of(0, safeLimit))
                : pppoePaymentRepository.findTopCustomersByCompletedPaymentsForTenant(tenant, start, end, PageRequest.of(0, safeLimit))) {
            result.add(TopCustomerPayment.builder()
                    .customerId((UUID) row[0])
                    .totalPaid(scale((BigDecimal) row[1]))
                    .build());
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Long> getPaymentsByStatus(LocalDate startDate, LocalDate endDate) {
        validateDateRange(startDate, endDate);
        Map<String, Long> result = new LinkedHashMap<>();
        for (PppoePaymentStatus status : PppoePaymentStatus.values()) {
            result.put("PPPOE_" + status.name(), 0L);
        }
        UUID tenant = callerTenant();
        LocalDateTime start = startDate.atStartOfDay();
        LocalDateTime end = endDate.atTime(LocalTime.MAX);
        for (Object[] row : tenant == null
                ? pppoePaymentRepository.countGroupedByStatus(start, end)
                : pppoePaymentRepository.countGroupedByStatusForTenant(tenant, start, end)) {
            result.put("PPPOE_" + row[0], (Long) row[1]);
        }
        result.put("HOTSPOT_SUCCESSFUL", countHotspot(tenant, true, start, end));
        result.put("HOTSPOT_FAILED", countHotspot(tenant, false, start, end));
        return result;
    }

    @Transactional(readOnly = true)
    public ProfitAndLossResponse getProfitAndLoss(LocalDate startDate, LocalDate endDate) {
        validateDateRange(startDate, endDate);
        LocalDateTime start = startDate.atStartOfDay();
        LocalDateTime end = endDate.atTime(LocalTime.MAX);
        
        // the caller's company (SYSADMIN: the selected one, or all companies)
        String companyScope = scopedQueryService.resolveEffectiveCompanyScope(null);

        // Revenue from account postings (account codes starting with 4)
        List<Object[]> revenuePostings = accountPostingRepository.sumByAccountPrefixAndDateRangeScoped(companyScope, "4%", start, end);
        BigDecimal totalRevenue = revenuePostings.stream()
            .map(row -> (BigDecimal) row[1])
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);
        
        // Expenses from account postings (account codes starting with 5,6,7)
        BigDecimal totalExpenses = accountPostingRepository.sumByAccountPrefixAndDateRangeScoped(companyScope, "5%", start, end).stream()
            .map(row -> (BigDecimal) row[1])
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .add(accountPostingRepository.sumByAccountPrefixAndDateRangeScoped(companyScope, "6%", start, end).stream()
                .map(row -> (BigDecimal) row[1])
                .reduce(BigDecimal.ZERO, BigDecimal::add))
            .add(accountPostingRepository.sumByAccountPrefixAndDateRangeScoped(companyScope, "7%", start, end).stream()
                .map(row -> (BigDecimal) row[1])
                .reduce(BigDecimal.ZERO, BigDecimal::add))
            .setScale(2, RoundingMode.HALF_UP);

        Map<String, BigDecimal> revenueBreakdown = new LinkedHashMap<>();
        for (Object[] row : revenuePostings) {
            revenueBreakdown.put((String) row[0], scale((BigDecimal) row[1]));
        }

        return ProfitAndLossResponse.builder()
                .startDate(startDate)
                .endDate(endDate)
                .totalRevenue(totalRevenue)
                .totalExpenses(totalExpenses)
                .netProfitLoss(totalRevenue.subtract(totalExpenses).setScale(2, RoundingMode.HALF_UP))
                .expenseBreakdown(getExpenseBreakdown(startDate, endDate))
                .revenueBreakdown(revenueBreakdown)
                .build();
    }

    @Transactional(readOnly = true)
    public List<ProfitAndLossTrendItem> getProfitAndLossTrend(int year, String interval) {
        LocalDate start = LocalDate.of(year, Month.JANUARY, 1);
        LocalDate end = LocalDate.of(year, Month.DECEMBER, 31);
        List<ProfitAndLossTrendItem> trend = new ArrayList<>();
        LocalDate cursor = start;
        while (!cursor.isAfter(end)) {
            LocalDate periodEnd = nextPeriodEnd(cursor, end, interval);
            ProfitAndLossResponse pnl = getProfitAndLoss(cursor, periodEnd);
            trend.add(ProfitAndLossTrendItem.builder()
                    .periodStart(cursor)
                    .periodEnd(periodEnd)
                    .revenue(pnl.getTotalRevenue())
                    .expenses(pnl.getTotalExpenses())
                    .netProfitLoss(pnl.getNetProfitLoss())
                    .build());
            cursor = periodEnd.plusDays(1);
        }
        return trend;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getProfitAndLossDashboard(LocalDate startDate, LocalDate endDate) {
        ProfitAndLossResponse pnl = getProfitAndLoss(startDate, endDate);
        Map<String, Object> widgets = new LinkedHashMap<>();
        widgets.put("totalRevenue", pnl.getTotalRevenue());
        widgets.put("totalExpenses", pnl.getTotalExpenses());
        widgets.put("netProfitLoss", pnl.getNetProfitLoss());
        widgets.put("expenseBreakdown", pnl.getExpenseBreakdown());
        widgets.put("revenueBreakdown", pnl.getRevenueBreakdown());
        return widgets;
    }

    /** No company for everyone except a SYSADMIN viewing all companies; an unknown company matches nothing. */
    private static final UUID NO_COMPANY = new UUID(0L, 0L);

    /**
     * The company whose figures the caller may see: null for a SYSADMIN viewing all
     * companies, otherwise the caller's (or the SYSADMIN-selected) company.
     */
    private UUID callerTenant() {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        if (scope == null) {
            return null;
        }
        UUID tenant = tenantRegistry.getId(scope);
        return tenant != null ? tenant : NO_COMPANY;
    }

    private long countPppoe(UUID tenant, PppoePaymentStatus status, LocalDateTime start, LocalDateTime end) {
        return tenant == null
                ? pppoePaymentRepository.countByStatusAndCreatedAtBetween(status, start, end)
                : pppoePaymentRepository.countByTenantIdAndStatusAndCreatedAtBetween(tenant, status, start, end);
    }

    private long countHotspot(UUID tenant, boolean successful, LocalDateTime start, LocalDateTime end) {
        return tenant == null
                ? triggerPaymentRepository.countBySuccessAndDatecreatedBetween(successful, start, end)
                : triggerPaymentRepository.countBySuccessForTenant(tenant, successful, start, end);
    }

    private Map<ExpenseCategory, BigDecimal> getExpenseBreakdown(LocalDate startDate, LocalDate endDate) {
        Map<ExpenseCategory, BigDecimal> result = new EnumMap<>(ExpenseCategory.class);
        for (ExpenseCategory category : ExpenseCategory.values()) {
            result.put(category, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }
        // the caller's company (SYSADMIN: the selected one, or all companies)
        String companyScope = scopedQueryService.resolveEffectiveCompanyScope(null);
        for (Object[] row : expenseRepository.sumByCategoryBetweenScoped(companyScope, startDate, endDate)) {
            ExpenseCategory category = parseCategory(row[0]);
            result.put(category, result.get(category).add(scale((BigDecimal) row[1])));
        }
        return result;
    }

    private ExpenseCategory parseCategory(Object rawCategory) {
        if (rawCategory == null) {
            return ExpenseCategory.OTHER;
        }
        try {
            return ExpenseCategory.valueOf(String.valueOf(rawCategory).trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return ExpenseCategory.OTHER;
        }
    }

    private LocalDate nextPeriodEnd(LocalDate cursor, LocalDate maxEnd, String interval) {
        String safeInterval = interval == null ? "monthly" : interval.toLowerCase();
        LocalDate end = switch (safeInterval) {
            case "daily" -> cursor;
            case "weekly" -> cursor.plusDays(6);
            case "quarterly" -> cursor.plusMonths(3).minusDays(1);
            case "yearly" -> cursor.plusYears(1).minusDays(1);
            case "monthly" -> cursor.plusMonths(1).minusDays(1);
            default -> throw new ApiException("Invalid interval. Use daily, weekly, monthly, quarterly, or yearly", HttpStatus.BAD_REQUEST);
        };
        return end.isAfter(maxEnd) ? maxEnd : end;
    }

    private void validateDateRange(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            throw new ApiException("startDate and endDate are required", HttpStatus.BAD_REQUEST);
        }
        if (endDate.isBefore(startDate)) {
            throw new ApiException("endDate cannot be before startDate", HttpStatus.BAD_REQUEST);
        }
    }

    private BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
