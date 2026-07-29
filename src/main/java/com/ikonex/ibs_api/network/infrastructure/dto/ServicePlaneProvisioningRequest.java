package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ServicePlaneProvisioningRequest {
    @NotBlank(message = "Target LAN interface is required")
    private String targetLanInterface;
}