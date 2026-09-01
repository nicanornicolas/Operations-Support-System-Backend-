package com.ikonex.ibs_api.finance.reports.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record FundsFlowSummaryResponse(
    String scopeLevel,
    String scopeId,
    LocalDate startDate,
    LocalDate endDate,
    BigDecimal mpesaInTransit,
    BigDecimal bankSettledFunds,
    BigDecimal pettyCashFunds,
    BigDecimal totalGrossCollected,
    BigDecimal totalUnreconciled,
    List<StationCollectionItem> stationCollections
) {
}
