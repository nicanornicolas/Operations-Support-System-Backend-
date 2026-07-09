package com.ikonex.ibs_api.finance.expense.dto;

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
public class ExpenseSummary {
    private LocalDate startDate;
    private LocalDate endDate;
    private BigDecimal totalExpenses;
    private Long expenseCount;
    private Map<ExpenseCategory, BigDecimal> expensesByCategory;
}
