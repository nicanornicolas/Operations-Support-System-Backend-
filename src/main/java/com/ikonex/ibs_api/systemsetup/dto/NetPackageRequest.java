package com.ikonex.ibs_api.systemsetup.dto;

import jakarta.validation.constraints.*;
import lombok.Data;
import java.math.BigDecimal;

@Data
public class NetPackageRequest {

    @NotBlank(message = "Package name is required")
    private String packageName;

    @NotNull(message = "Price is required")
    @DecimalMin(value = "0.0", inclusive = false, message = "Price must be greater than 0")
    private BigDecimal price;

    // Hourly, Daily, Weekly, Monthly, Special Offers, Unlimited
    private String packageCategory;

    // Min, hours, days, weeks, months
    private String validityType;

    @Min(value = 1, message = "Validity value must be at least 1")
    private Integer validityValue;

    // kbps, mbps, gbps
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
}