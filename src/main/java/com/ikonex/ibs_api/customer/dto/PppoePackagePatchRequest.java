package com.ikonex.ibs_api.customer.dto;

import lombok.Data;

/** Partial update of a PPPoE package: only the fields that are sent are changed. */
@Data
public class PppoePackagePatchRequest {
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
    /** false withdraws the package from sale; customers already on it keep it. */
    private Boolean isActive;
}
