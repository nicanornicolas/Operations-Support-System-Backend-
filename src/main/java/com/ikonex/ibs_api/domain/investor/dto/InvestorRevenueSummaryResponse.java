package com.ikonex.ibs_api.domain.investor.dto;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

public record InvestorRevenueSummaryResponse(
    UUID investorId,
    String companyId,
    YearMonth periodYearMonth,
    BigDecimal totalGrossRevenue,
    BigDecimal hotspotGrossRevenue,
    BigDecimal hotspotMaintenanceFee,
    Integer activePppoeSubscribers,
    BigDecimal pppoeMaintenanceFee,
    BigDecimal totalMaintenanceDue,
    BigDecimal netInvestorPayout,
    List<RouterAttributionItem> routerBreakdown
) {
}
