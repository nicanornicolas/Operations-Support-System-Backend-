package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.util.UUID;

/**
 * Returned once M-Pesa has accepted an STK push. {@code paymentId} is what the caller polls with
 * {@code GET /api/v1/pppoe/payments/{paymentId}}; the payment starts PENDING.
 */
@Data
@Builder
public class PppoeStkPushResponse {
    private UUID paymentId;
    private String checkoutRequestId;
    private String status;
}
