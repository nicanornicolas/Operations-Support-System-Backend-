package com.ikonex.ibs_api.analytics.dto;

import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProfitAndLossResponse {
    private LocalDate startDate;
    private LocalDate endDate;
    private BigDecimal totalRevenue;
    private BigDecimal totalExpenses;
    private BigDecimal netProfitLoss;
    private Map<ExpenseCategory, BigDecimal> expenseBreakdown;
    private Map<String, BigDecimal> revenueBreakdown;
}
