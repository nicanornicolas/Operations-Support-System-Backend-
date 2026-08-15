package com.ikonex.ibs_api.network.ipam.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IpPoolResponse {
    private String poolName;
    private String subnet;
    private String gateway;
    private Integer totalIps;
    private Integer usedIps;
    private Integer availableIps;
    private Double utilizationPercentage;
    private String serviceType;
}
