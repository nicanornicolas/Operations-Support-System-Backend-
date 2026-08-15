package com.ikonex.ibs_api.finance.reports.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record ProfitLossReport(
    String companyId,
    LocalDateTime startDate,
    LocalDateTime endDate,
    List<ReportLineItem> revenue,
    List<ReportLineItem> expenses,
    BigDecimal totalRevenue,
    BigDecimal totalExpenses,
    BigDecimal netIncome
) {
}
