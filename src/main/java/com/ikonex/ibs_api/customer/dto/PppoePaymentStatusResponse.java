package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** Status of one PPPoE payment, for the screen that waits on an STK push. */
@Data
@Builder
public class PppoePaymentStatusResponse {
    private UUID id;
    private UUID customerId;
    private String checkoutRequestId;
    private String mpesaReceipt;
    private String phoneNumber;
    private BigDecimal amount;
    /** PENDING, COMPLETED, FAILED or CANCELLED. */
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
