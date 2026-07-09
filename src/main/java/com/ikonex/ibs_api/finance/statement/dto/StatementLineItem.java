package com.ikonex.ibs_api.finance.statement.dto;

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
public class StatementLineItem {
    private LocalDate date;
    private String description;
    private String type;
    private BigDecimal charge;
    private BigDecimal payment;
}
