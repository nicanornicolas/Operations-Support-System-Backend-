package com.ikonex.ibs_api.analytics.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProfitAndLossTrendItem {
    private LocalDate periodStart;
    private LocalDate periodEnd;
    private BigDecimal revenue;
    private BigDecimal expenses;
    private BigDecimal netProfitLoss;
}
