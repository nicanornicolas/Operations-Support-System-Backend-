package com.ikonex.ibs_api.systemsetup.dto;

import jakarta.validation.constraints.*;
import lombok.Data;
import java.math.BigDecimal;

@Data
public class NetPackageRequest {

    @NotBlank(message = "Package name is required")
    private String packageName;

    private String companyId;

    @NotNull(message = "Price is required")
    @DecimalMin(value = "0.0", inclusive = false, message = "Price must be greater than 0")
    private BigDecimal price;

    private String packageCategory;

    /** HOTSPOT (default) or TV. TV packages are sold only on the TV portal, hotspot ones only on the hotspot portal. */
    private String serviceType;

    private String validityType;

    @Min(value = 1, message = "Validity value must be at least 1")
    private Integer validityValue;

    private String bandwidthType;

    private Boolean activeStatus = true;

    private Integer speedDownload;

    private Integer speedUpload;

    private Boolean enableBurst = false;

    private String rateLimit;

    private String burstLimit;

    private String burstThreshold;

    private String burstTime;

    private String createdBy;

    private Integer maxDevices;

    // RADIUS quota/policy attributes pushed to FreeRADIUS at provisioning.
    private Integer idleTimeoutSeconds;

    private Integer acctInterimIntervalSeconds;

    private Long dataCapMb;

    private String loginTimeWindow;
}
