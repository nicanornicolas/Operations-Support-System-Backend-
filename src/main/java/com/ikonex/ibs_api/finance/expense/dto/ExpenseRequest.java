package com.ikonex.ibs_api.finance.expense.dto;

import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class ExpenseRequest {
    @NotNull
    @DecimalMin(value = "0.01")
    private BigDecimal amount;

    @NotBlank
    @Size(max = 255)
    private String description;

    @NotNull
    private ExpenseCategory category;

    @NotNull
    private LocalDate expenseDate;

    private String receiptUrl;

    private String vendorName;

    private String referenceNumber;
}
