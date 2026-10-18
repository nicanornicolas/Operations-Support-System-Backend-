package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Data;
import java.math.BigDecimal;


@Data
public class NetPackagePatchRequest {

    private String packageName;

    private String companyId;

    private BigDecimal price;

    private String packageCategory;

    /** Fixed once the package exists; sending the current value is accepted, another one is 409. */
    private String serviceType;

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

    private Integer maxDevices;

    // RADIUS quota/policy attributes pushed to FreeRADIUS at provisioning.
    private Integer idleTimeoutSeconds;

    private Integer acctInterimIntervalSeconds;

    private Long dataCapMb;

    private String loginTimeWindow;
}
