package com.ikonex.ibs_api.customer.dto;

import lombok.Builder;
import lombok.Data;

import java.util.UUID;

@Data
@Builder
public class PppoeAccountSummary {
    private UUID id;
    private String username;
    private String routerIp;
    private Long networkDeviceId;
    private String status;
    private Boolean isActive;
}