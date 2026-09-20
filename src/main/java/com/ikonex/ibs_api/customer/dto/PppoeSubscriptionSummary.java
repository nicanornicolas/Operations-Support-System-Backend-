package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
public class PppoeSubscriptionSummary {
    private UUID id;
    private UUID packageId;
    private String packageName;
    private String status;
    private LocalDate startDate;
    private LocalDate expiryDate;
    private Boolean isActive;
}