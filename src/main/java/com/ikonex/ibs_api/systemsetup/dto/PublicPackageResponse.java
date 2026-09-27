package com.ikonex.ibs_api.systemsetup.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * Package as shown to an anonymous captive-portal visitor (#17). A strict subset
 * of {@link NetPackageResponse} with the SAME field names, so existing portal code
 * keeps working; staff/internal fields (approval, audit, burst and RADIUS policy
 * tuning) are not exposed.
 */
@Data
@Builder
@Schema(description = "Public captive-portal package. Same field names as the admin NetPackageResponse, staff fields removed.")
public class PublicPackageResponse {

    @Schema(description = "net_packages.idxno. Submit as packageId to POST /api/v1/hotspot/initiate.")
    private Long idxno;
    private String packageName;
    @Schema(description = "Owning tenant code; the portal sends it back as companyId on /hotspot/initiate.")
    private String companyId;
    @DecimalString
    @Schema(description = "KES decimal string, scale 2. The server re-reads this price at /hotspot/initiate; it is the STK amount.",
            type = "string", example = "50.00")
    private BigDecimal price;
    @Schema(description = "Duration bucket used for grouping in the portal (Hourly, Daily, Weekly, Monthly, ...).")
    private String packageCategory;
    @Schema(description = "Product: HOTSPOT | TV.")
    private String serviceType;
    private String validityType;
    private Integer validityValue;
    private String bandwidthType;
    @Schema(description = "Always true in this list (only active, approved packages are returned).")
    private Boolean activeStatus;
    private Integer speedDownload;
    private Integer speedUpload;
    private Integer maxDevices;
    private Long dataCapMb;
}
