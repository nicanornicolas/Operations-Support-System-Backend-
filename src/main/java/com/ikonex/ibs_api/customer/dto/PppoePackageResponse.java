
package com.ikonex.ibs_api.customer.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PppoePackageResponse {
    private UUID id;
    private String name;
    private Long uploadSpeed;
    private Long downloadSpeed;
    private Integer durationDays;
    private java.math.BigDecimal price;
    private String mikrotikRateLimit;
    private Integer maxDevices;
    private Integer idleTimeoutSeconds;
    private Integer acctInterimIntervalSeconds;
    private Long dataCapMb;
    private String loginTimeWindow;
    private Boolean isActive;
}
