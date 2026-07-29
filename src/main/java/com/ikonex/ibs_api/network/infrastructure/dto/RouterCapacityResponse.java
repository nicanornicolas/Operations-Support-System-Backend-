package com.ikonex.ibs_api.network.infrastructure.dto;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RouterCapacityResponse {
    private Long id;
    private String name;
    private String ipAddress;
    private Integer currentSessions;
    private Integer maxSessions;
    private Integer cpuUsage;
    private Double loadFactor;
    private String healthStatus;
}