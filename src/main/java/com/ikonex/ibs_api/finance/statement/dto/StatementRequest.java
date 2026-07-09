package com.ikonex.ibs_api.finance.statement.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

@Data
public class StatementRequest {
    @NotNull
    private UUID customerId;

    private LocalDate startDate;

    private LocalDate endDate;

    private YearMonth yearMonth;
}
