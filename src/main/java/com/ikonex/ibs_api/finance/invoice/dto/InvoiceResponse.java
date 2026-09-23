package com.ikonex.ibs_api.finance.invoice.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class InvoiceResponse {

    private Long id;

    private String invoiceNumber;

    private String companyId;

    private UUID customerId;

    private Long customerIdxno;

    private String customerName;

    private String customerPhone;

    private UUID subscriptionId;

    private UUID packageId;

    private String packageName;

    private BigDecimal amount;

    private BigDecimal taxAmount;

    private String status;

    private LocalDate dueDate;

    private LocalDateTime paidAt;

    private String paymentReference;

    private String createdByUsername;

    private LocalDateTime createdAt;
}