package com.ikonex.ibs_api.finance.reports.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record BalanceSheetReport(
    String companyId,
    LocalDateTime asOfDate,
    List<ReportLineItem> assets,
    List<ReportLineItem> liabilities,
    List<ReportLineItem> equity,
    BigDecimal totalAssets,
    BigDecimal totalLiabilities,
    BigDecimal totalEquity,
    boolean isBalanced
) {
}
