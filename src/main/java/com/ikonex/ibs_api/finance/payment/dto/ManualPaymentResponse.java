package com.ikonex.ibs_api.finance.payment.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class ManualPaymentResponse {

    private UUID paymentId;

    private String referenceNumber;

    private BigDecimal amount;

    private String channel;

    private LocalDateTime expiresAt;

    private LocalDateTime recordedAt;
}