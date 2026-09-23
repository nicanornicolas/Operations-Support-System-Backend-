package com.ikonex.ibs_api.finance.invoice.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.UUID;

@Data
public class ManualInvoiceRequest {

    private Long customerIdxno;

    private UUID accountId;

    private UUID subscriptionId;

    private UUID packageId;

    /** When null, the scheduler/subscription package price is used. */
    private BigDecimal amount;

    private BigDecimal taxAmount;

    private String packageName;
}