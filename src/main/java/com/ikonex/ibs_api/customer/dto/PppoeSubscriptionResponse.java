package com.ikonex.ibs_api.customer.dto;

import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class PppoeSubscriptionResponse {
    private UUID id;
    private UUID customerId;
    private UUID accountId;
    private UUID packageId;
    private String packageName;
    private LocalDate startDate;
    private LocalDate expiryDate;
    private Long daysRemaining;
    private PppoeSubscriptionStatus status;
    private Boolean isActive;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
