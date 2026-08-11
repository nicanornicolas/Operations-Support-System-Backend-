package com.ikonex.ibs_api.network.infrastructure.dto;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RouterValidationResponse {
    private String identity;
    private String model;
    private String architecture;
    private String routerosVersion;
    private String serialNumber;
    private String cpu;
    private String cpuCount;
    private String totalMemory;
    private String freeMemory;
}