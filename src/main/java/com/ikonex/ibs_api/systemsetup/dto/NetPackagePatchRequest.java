package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Data;
import java.math.BigDecimal;

// All fields are optional — only provided fields will be updated (PATCH)
@Data
public class NetPackagePatchRequest {

    private String packageName;

    private BigDecimal price;

    private String packageCategory;

    private String validityType;

    private Integer validityValue;

    private String bandwidthType;

    private Boolean activeStatus;

    private Integer speedDownload;

    private Integer speedUpload;

    private Boolean enableBurst;

    private String rateLimit;

    private String burstLimit;

    private String burstThreshold;

    private String burstTime;

    private String approvedBy;

    private Boolean isApproved;
}