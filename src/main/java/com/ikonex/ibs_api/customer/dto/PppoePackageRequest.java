
package com.ikonex.ibs_api.customer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class PppoePackageRequest {
    @NotBlank(message = "Package name is required")
    private String name;

    @NotNull(message = "Upload speed is required")
    private Long uploadSpeed;

    @NotNull(message = "Download speed is required")
    private Long downloadSpeed;

    @NotNull(message = "Duration days is required")
    private Integer durationDays;

    /** What one period costs, in KES. An M-Pesa renewal must pay at least this. */
    @NotNull(message = "Price is required")
    private java.math.BigDecimal price;

    private String mikrotikRateLimit;

    private Integer maxDevices;

    // RADIUS quota/policy attributes pushed to FreeRADIUS at provisioning.
    private Integer idleTimeoutSeconds;

    private Integer acctInterimIntervalSeconds;

    private Long dataCapMb;

    private String loginTimeWindow;
}
