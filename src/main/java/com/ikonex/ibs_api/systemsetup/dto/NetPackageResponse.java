package com.ikonex.ibs_api.systemsetup.dto;

import lombok.Builder;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
public class NetPackageResponse {

    private Long idxno;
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
    private LocalDateTime dateCreated;
    private String createdBy;
    private String approvedBy;
    private Boolean isApproved;
    private Integer maxDevices;
    private Integer idleTimeoutSeconds;
    private Integer acctInterimIntervalSeconds;
    private Long dataCapMb;
    private String loginTimeWindow;

    private String companyId;
}