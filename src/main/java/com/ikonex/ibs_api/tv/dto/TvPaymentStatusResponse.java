package com.ikonex.ibs_api.tv.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class TvPaymentStatusResponse {
    private String transactionReference;
    private String state;
    private LocalDateTime settledAt;
    private String failedReason;
    private LocalDateTime provisionedAt;
    private Integer provisioningAttempts;
    private LocalDateTime tvEntitlementExpiresAt;
}
