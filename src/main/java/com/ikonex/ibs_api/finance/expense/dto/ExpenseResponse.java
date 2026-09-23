package com.ikonex.ibs_api.finance.expense.dto;

import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExpenseResponse {
    private UUID id;
    private BigDecimal amount;
    private String description;
    private ExpenseCategory category;
    private LocalDate expenseDate;
    private String receiptUrl;
    private Long createdById;
    private String createdByUsername;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private String stationId;
    private String companyId;
    private String expenseNumber;
    private String vendorName;
    private String referenceNumber;
    private String recordedByUsername;
}
