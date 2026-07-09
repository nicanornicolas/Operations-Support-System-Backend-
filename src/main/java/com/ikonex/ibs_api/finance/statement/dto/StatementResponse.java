package com.ikonex.ibs_api.finance.statement.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StatementResponse {
    private UUID id;
    private UUID customerId;
    private LocalDate startDate;
    private LocalDate endDate;
    private String pdfUrl;
    private BigDecimal totalCharges;
    private BigDecimal totalPayments;
    private BigDecimal balanceDue;
    private LocalDateTime createdAt;
    private String stationId;
    private String companyId;
    private List<StatementLineItem> lineItems;
}
