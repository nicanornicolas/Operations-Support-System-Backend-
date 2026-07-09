package com.ikonex.ibs_api.customer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RadiusAuthResponse {
    private String result;
    private String reason;
    private String mikrotikRateLimit;
    private String routerIp;
}
