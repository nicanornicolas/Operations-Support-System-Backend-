package com.ikonex.ibs_api.equipment.dto;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Data
@Schema(description = "Partial update. A null or absent field means 'leave unchanged'. To set a nullable field to "
        + "null, name it in clearFields. A patch that changes nothing returns the current row and writes no history. "
        + "Every effective change writes one history row with the operator and a {field:{from,to}} diff.")
public class PatchEquipmentRequest {

    @Size(max = 100)
    @Schema(description = "New asset tag (e.g. to correct a placeholder). Unique case-insensitively (409).")
    private String assetTag;

    @Schema(allowableValues = {"ROUTER", "SWITCH", "CPE_MODEM", "ONU", "ANTENNA", "SMART_TV", "WIFI_AP", "CABLE"})
    private String type;

    @Size(max = 120)
    private String model;

    @Size(max = 160)
    @Schema(description = "New serial. Unique case-insensitively (409). Correcting a PLACEHOLDER/MISSING serial "
            + "moves dataQuality to VERIFIED and is recorded as DATA_QUALITY_CORRECTION.")
    private String serialNumber;

    @DecimalMin(value = "0.00")
    @Digits(integer = 17, fraction = 2)
    @Schema(type = "string", example = "4500.00")
    private BigDecimal costPrice;

    @DecimalMin(value = "0.00")
    @Digits(integer = 17, fraction = 2)
    @Schema(type = "string", description = "Must be <= the resulting costPrice (422).", example = "1500.00")
    private BigDecimal paidSoFar;

    @Schema(allowableValues = {"IN_STOCK", "INSTALLED", "RETURNED", "DAMAGED", "SOLD", "RMA"})
    private String status;

    private LocalDate acquiredAt;

    @Size(max = 50)
    @Schema(description = "Only an unscoped SYSADMIN may move an asset to another company (403 otherwise).")
    private String companyId;

    @Size(max = 50)
    private String stationId;

    private Long assignedToUserIdxno;
    private Long linkedNetworkDeviceId;
    private Long linkedNetworkRouterIdxno;
    private Long linkedCustomerDeviceId;

    @Schema(allowableValues = {"VERIFIED", "PLACEHOLDER", "MISSING"}, nullable = true,
            description = "Optional override, same rules as on create. Omit to derive.")
    private String dataQuality;

    @ArraySchema(schema = @Schema(allowableValues = {"model", "serialNumber", "acquiredAt", "stationId",
            "assignedToUserIdxno", "linkedNetworkDeviceId", "linkedNetworkRouterIdxno", "linkedCustomerDeviceId",
            "companyId"}),
            arraySchema = @Schema(description = "Fields to set to null. A field may not be both set and cleared (400). "
                    + "Unknown or non-clearable names are rejected (400). companyId can only be cleared by an "
                    + "unscoped SYSADMIN."))
    private List<String> clearFields;

    @Size(max = 500)
    @Schema(description = "Operator's note, stored on the history row. Required when setting dataQuality VERIFIED on a "
            + "serial that matches the placeholder pattern (an audited override).", nullable = true)
    private String reason;
}
