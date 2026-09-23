package com.ikonex.ibs_api.finance.reports.service;

import com.ikonex.ibs_api.finance.coa.entity.ChartOfAccount;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.repository.ChartOfAccountRepository;
import com.ikonex.ibs_api.finance.reports.dto.BalanceSheetReport;
import com.ikonex.ibs_api.finance.reports.dto.CashFlowReport;
import com.ikonex.ibs_api.finance.reports.dto.FundsFlowSummaryResponse;
import com.ikonex.ibs_api.finance.reports.dto.ProfitLossReport;
import com.ikonex.ibs_api.finance.reports.dto.ReportLineItem;
import com.ikonex.ibs_api.finance.reports.dto.StationCollectionItem;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class FinanceReportService {

    private final AccountPostingRepository postingRepository;
    private final ChartOfAccountRepository coaRepository;
    private final ScopedQueryService scopedQueryService;

    public ProfitLossReport generateProfitLoss(String companyId, LocalDateTime startDate, LocalDateTime endDate) {
        log.info("Generating P&L report for company: {}, period: {} to {}", companyId, startDate, endDate);

        // R-05: resolve RLS scope — the request param may not widen the caller's scope.
        String scope = scopedQueryService.resolveEffectiveCompanyScope(companyId);

        List<Object[]> revenueData = postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "4%", startDate, endDate);
        List<Object[]> expenseData5 = postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "5%", startDate, endDate);
        List<Object[]> expenseData6 = postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "6%", startDate, endDate);
        List<Object[]> expenseData7 = postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "7%", startDate, endDate);

        Map<String, String> accountNames = getAccountNameMap();

        List<ReportLineItem> revenue = buildLineItems(revenueData, accountNames);
        List<ReportLineItem> expenses = buildLineItems(expenseData5, accountNames);
        expenses.addAll(buildLineItems(expenseData6, accountNames));
        expenses.addAll(buildLineItems(expenseData7, accountNames));

        BigDecimal totalRevenue = sumAmounts(revenue);
        BigDecimal totalExpenses = sumAmounts(expenses);
        BigDecimal netIncome = totalRevenue.subtract(totalExpenses);

        return new ProfitLossReport(companyId, startDate, endDate, revenue, expenses, totalRevenue, totalExpenses, netIncome);
    }

    public BalanceSheetReport generateBalanceSheet(String companyId, LocalDateTime asOfDate) {
        log.info("Generating Balance Sheet report for company: {}, as of: {}", companyId, asOfDate);

        String scope = scopedQueryService.resolveEffectiveCompanyScope(companyId);

        List<Object[]> assetData = postingRepository.sumByAccountPrefixAsOfDateScoped(scope, "1%", asOfDate);
        List<Object[]> liabilityData = postingRepository.sumByAccountPrefixAsOfDateScoped(scope, "2%", asOfDate);
        List<Object[]> equityData = postingRepository.sumByAccountPrefixAsOfDateScoped(scope, "3%", asOfDate);

        Map<String, String> accountNames = getAccountNameMap();

        List<ReportLineItem> assets = buildLineItems(assetData, accountNames);
        List<ReportLineItem> liabilities = buildLineItems(liabilityData, accountNames);
        List<ReportLineItem> equity = buildLineItems(equityData, accountNames);

        BigDecimal totalAssets = sumAmounts(assets);
        BigDecimal totalLiabilities = sumAmounts(liabilities);

        BigDecimal cumulativeRevenue = postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "4%", LocalDateTime.of(2000, 1, 1, 0, 0, 0), asOfDate)
                .stream().map(obj -> (BigDecimal) obj[1]).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cumulativeExpenses = postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "5%", LocalDateTime.of(2000, 1, 1, 0, 0, 0), asOfDate)
                .stream().map(obj -> (BigDecimal) obj[1]).reduce(BigDecimal.ZERO, BigDecimal::add);
        cumulativeExpenses = cumulativeExpenses.add(
                postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "6%", LocalDateTime.of(2000, 1, 1, 0, 0, 0), asOfDate)
                        .stream().map(obj -> (BigDecimal) obj[1]).reduce(BigDecimal.ZERO, BigDecimal::add));
        cumulativeExpenses = cumulativeExpenses.add(
                postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "7%", LocalDateTime.of(2000, 1, 1, 0, 0, 0), asOfDate)
                        .stream().map(obj -> (BigDecimal) obj[1]).reduce(BigDecimal.ZERO, BigDecimal::add));

        BigDecimal currentPeriodEarnings = cumulativeRevenue.subtract(cumulativeExpenses);
        equity.add(new ReportLineItem("3999", "Current Period Earnings", currentPeriodEarnings));

        BigDecimal totalEquity = sumAmounts(equity);
        boolean isBalanced = totalAssets.setScale(2, RoundingMode.HALF_UP)
                .equals(totalLiabilities.add(totalEquity).setScale(2, RoundingMode.HALF_UP));

        return new BalanceSheetReport(companyId, asOfDate, assets, liabilities, equity, totalAssets, totalLiabilities, totalEquity, isBalanced);
    }

    public CashFlowReport generateCashFlow(String companyId, LocalDateTime startDate, LocalDateTime endDate) {
        log.info("Generating Cash Flow report for company: {}, period: {} to {}", companyId, startDate, endDate);

        String scope = scopedQueryService.resolveEffectiveCompanyScope(companyId);

        List<Object[]> cashData = postingRepository.sumByAccountPrefixAndDateRangeScoped(scope, "11%", startDate, endDate);
        Map<String, String> accountNames = getAccountNameMap();

        List<ReportLineItem> cashInflows = new ArrayList<>();
        List<ReportLineItem> cashOutflows = new ArrayList<>();
        BigDecimal netCashFlow = BigDecimal.ZERO;

        for (Object[] row : cashData) {
            String accountCode = (String) row[0];
            BigDecimal amount = (BigDecimal) row[1];
            String accountName = accountNames.getOrDefault(accountCode, accountCode);

            if (amount.compareTo(BigDecimal.ZERO) > 0) {
                cashInflows.add(new ReportLineItem(accountCode, accountName, amount));
                netCashFlow = netCashFlow.add(amount);
            } else {
                cashOutflows.add(new ReportLineItem(accountCode, accountName, amount.abs()));
                netCashFlow = netCashFlow.add(amount);
            }
        }

        BigDecimal openingCashBalance = postingRepository.sumByAccountPrefixAsOfDateScoped(scope, "11%", startDate)
                .stream().map(obj -> (BigDecimal) obj[1]).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal closingCashBalance = openingCashBalance.add(netCashFlow);

        return new CashFlowReport(companyId, startDate, endDate, cashInflows, cashOutflows, netCashFlow, openingCashBalance, closingCashBalance);
    }

    private List<ReportLineItem> buildLineItems(List<Object[]> data, Map<String, String> accountNames) {
        List<ReportLineItem> items = new ArrayList<>();
        for (Object[] row : data) {
            String accountCode = (String) row[0];
            BigDecimal amount = (BigDecimal) row[1];
            String accountName = accountNames.getOrDefault(accountCode, accountCode);
            items.add(new ReportLineItem(accountCode, accountName, amount));
        }
        return items;
    }

    private BigDecimal sumAmounts(List<ReportLineItem> items) {
        return items.stream().map(ReportLineItem::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Map<String, String> getAccountNameMap() {
        return coaRepository.findAllByIsActiveTrue().stream()
                .collect(Collectors.toMap(ChartOfAccount::getCode, ChartOfAccount::getName, (a, b) -> a));
    }

    public FundsFlowSummaryResponse getFundsFlowSummary(String companyId, String stationId, LocalDate startDate, LocalDate endDate) {
        log.info("Generating funds flow summary for company: {}, station: {}, period: {} to {}", companyId, stationId, startDate, endDate);

        // R-05: never aggregate across tenants — the effective company scope wins.
        String scope = scopedQueryService.resolveEffectiveCompanyScope(companyId);

        LocalDateTime startDateTime = startDate.atStartOfDay();
        LocalDateTime endDateTime = endDate.atTime(23, 59, 59);

        BigDecimal mpesaInTransit = postingRepository.sumForAccountInWindowScoped(scope, "1110", startDateTime, endDateTime);
        BigDecimal bankSettledFunds = postingRepository.sumForAccountInWindowScoped(scope, "2100", startDateTime, endDateTime);
        BigDecimal pettyCashFunds = postingRepository.sumForAccountInWindowScoped(scope, "1130", startDateTime, endDateTime);

        BigDecimal hotspotRevenue = postingRepository.sumForAccountInWindowScoped(scope, "4100", startDateTime, endDateTime);
        BigDecimal pppoeRevenue = postingRepository.sumForAccountInWindowScoped(scope, "4200", startDateTime, endDateTime);
        BigDecimal totalGrossCollected = hotspotRevenue.add(pppoeRevenue);

        BigDecimal totalUnreconciled = mpesaInTransit;

        String scopeLevel = stationId != null ? "STATION" : (companyId != null ? "COMPANY" : "SYSTEM");
        String scopeId = stationId != null ? stationId : companyId;

        List<StationCollectionItem> stationCollections = getStationCollections(scope, startDateTime, endDateTime);

        return new FundsFlowSummaryResponse(
                scopeLevel,
                scopeId,
                startDate,
                endDate,
                mpesaInTransit,
                bankSettledFunds,
                pettyCashFunds,
                totalGrossCollected,
                totalUnreconciled,
                stationCollections
        );
    }

    private List<StationCollectionItem> getStationCollections(String companyId, LocalDateTime start, LocalDateTime end) {
        List<Object[]> results = postingRepository.findRevenueByStation(companyId, start, end);
        List<StationCollectionItem> items = new ArrayList<>();

        for (Object[] result : results) {
            Long stationId = ((Number) result[0]).longValue();
            String stationName = (String) result[1];
            BigDecimal hotspotCollections = (BigDecimal) result[2];
            BigDecimal pppoeCollections = (BigDecimal) result[3];
            BigDecimal totalCollections = hotspotCollections.add(pppoeCollections);
            Integer activeSubscribers = ((Number) result[4]).intValue();

            items.add(new StationCollectionItem(
                    stationId,
                    stationName,
                    hotspotCollections,
                    pppoeCollections,
                    totalCollections,
                    activeSubscribers
            ));
        }

        return items;
    }
}
