package com.ikonex.ibs_api.network.infrastructure.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OnboardRouterVpnRequest {
    @NotBlank(message = "Router name is required")
    private String routerName;

    @NotBlank(message = "MikroTik public key is required")
    private String mikrotikPublicKey;

    private Long stationIdxno;
    private String location;
    private String description;

    /** Optional company code (e.g. "CMP-BDK-001", "BDK"). Super-admin explicit override; staff locked to scope. */
    private String companyCode;
}