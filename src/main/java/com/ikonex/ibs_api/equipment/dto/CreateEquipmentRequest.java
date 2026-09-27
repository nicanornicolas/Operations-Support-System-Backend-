package com.ikonex.ibs_api.equipment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Schema(description = "Create equipment asset request. String values are trimmed. Money in KES; "
        + "paidSoFar must not exceed costPrice (422).")
public class CreateEquipmentRequest {
    @NotBlank
    @Size(max = 100)
    @Schema(description = "Asset tag. Unique case-insensitively after trimming (409 on duplicate).")
    private String assetTag;

    @NotBlank
    @Schema(allowableValues = {"ROUTER", "SWITCH", "CPE_MODEM", "ONU", "ANTENNA", "SMART_TV", "WIFI_AP", "CABLE"},
            description = "Case-insensitive on input; stored uppercase.")
    private String type;

    @Size(max = 120)
    private String model;

    @Size(max = 160)
    @Schema(description = "Physical serial. Optional: omit or send null when unknown (dataQuality becomes MISSING). "
            + "Unique case-insensitively after trimming (409 on duplicate).", nullable = true)
    private String serialNumber;

    @DecimalMin(value = "0.00")
    @Digits(integer = 17, fraction = 2)
    @Schema(type = "string", description = "Defaults to 0.00.", example = "4500.00")
    private BigDecimal costPrice;

    @DecimalMin(value = "0.00")
    @Digits(integer = 17, fraction = 2)
    @Schema(type = "string", description = "Defaults to 0.00. Must be <= costPrice.", example = "1500.00")
    private BigDecimal paidSoFar;

    @NotBlank
    @Schema(allowableValues = {"IN_STOCK", "INSTALLED", "RETURNED", "DAMAGED", "SOLD", "RMA"})
    private String status;

    @Schema(description = "Date-only, Africa/Nairobi calendar date.")
    private LocalDate acquiredAt;

    @Size(max = 50)
    @Schema(description = "Owning company. Non-SYSADMIN callers may only send their own company (403 otherwise); "
            + "defaults to the caller's effective company scope.")
    private String companyId;

    @Size(max = 50)
    private String stationId;

    private Long assignedToUserIdxno;
    private Long linkedNetworkDeviceId;
    private Long linkedNetworkRouterIdxno;
    private Long linkedCustomerDeviceId;

    @Schema(description = "Optional override. PLACEHOLDER flags a stand-in serial; VERIFIED is rejected (422) when the "
            + "serial matches the placeholder pattern unless a reason is given (audited override); MISSING requires an "
            + "empty serial. Omit to derive.",
            allowableValues = {"VERIFIED", "PLACEHOLDER", "MISSING"}, nullable = true)
    private String dataQuality;

    @Size(max = 500)
    @Schema(description = "Operator's note, stored on the history row. Required when setting dataQuality VERIFIED on a "
            + "serial that matches the placeholder pattern (an audited override).", nullable = true)
    private String reason;
}
