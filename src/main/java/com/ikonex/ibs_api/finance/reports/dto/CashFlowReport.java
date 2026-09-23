package com.ikonex.ibs_api.finance.reports.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record CashFlowReport(
    String companyId,
    LocalDateTime startDate,
    LocalDateTime endDate,
    List<ReportLineItem> cashInflows,
    List<ReportLineItem> cashOutflows,
    BigDecimal netCashFlow,
    BigDecimal openingCashBalance,
    BigDecimal closingCashBalance
) {
}
