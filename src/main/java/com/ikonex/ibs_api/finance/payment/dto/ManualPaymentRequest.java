package com.ikonex.ibs_api.finance.payment.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.UUID;

@Data
public class ManualPaymentRequest {

    private Long customerIdxno;

    private UUID accountId;

    private UUID subscriptionId;

    private BigDecimal amount;

    /** CASH | BANK_TRANSFER */
    private String channel;

    private String notes;

    private Long invoiceId;
}