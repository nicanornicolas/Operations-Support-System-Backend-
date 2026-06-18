
package com.ikonex.ibs_api.customer.dto;

import lombok.Data;

@Data
public class PppoePackageRequest {
    private String name;
    private Long uploadSpeed;
    private Long downloadSpeed;
    private Integer durationDays;
    private String mikrotikRateLimit;
}
