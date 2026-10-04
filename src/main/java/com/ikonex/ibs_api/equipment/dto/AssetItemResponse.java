package com.ikonex.ibs_api.equipment.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * One equipment asset. Field names up to {@code sold} are the original contract the
 * frontend adapter reads and are kept unchanged; everything after is additive.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Equipment asset row. Money is a KES decimal string at scale 2; timestamps are UTC instants.")
public class AssetItemResponse {

    @Schema(description = "Asset id (asset_item.asset_id).", example = "42")
    private Long id;

    @Schema(description = "Asset tag. Same value as assetTag; kept for the existing adapter.", example = "CPE-0042")
    private String name;

    @Schema(description = "Asset type. Stable uppercase enum, append-only.",
            allowableValues = {"ROUTER", "SWITCH", "CPE_MODEM", "ONU", "ANTENNA", "SMART_TV", "WIFI_AP", "CABLE"})
    private String type;

    private String model;

    @Schema(description = "Physical serial number, or null when none is recorded (dataQuality = MISSING). "
            + "When dataQuality = PLACEHOLDER this value is a stand-in, not a verified physical serial.",
            nullable = true)
    private String serialNumber;

    @Schema(description = "Lifecycle status. Stable uppercase enum, append-only. INSTALLED means deployed at a "
            + "subscriber or site (legacy UI label: assigned).",
            allowableValues = {"IN_STOCK", "INSTALLED", "RETURNED", "DAMAGED", "SOLD", "RMA"})
    private String status;

    @DecimalString
    @Schema(type = "string", description = "Purchase cost, KES, scale 2. Never negative.", example = "4500.00")
    private BigDecimal costPrice;

    @DecimalString
    @Schema(type = "string", description = "Amount paid toward costPrice so far, KES, scale 2. 0 <= paidSoFar <= costPrice "
            + "for every write since this release (legacy rows may violate it; unpaidBalance floors at 0).",
            example = "1500.00")
    private BigDecimal paidSoFar;

    @Schema(description = "When the asset row was created. UTC instant.", example = "2026-09-26T07:15:00Z")
    private Instant createdAt;

    @Schema(description = "Assigned subscriber display name: users.full_name, falling back to users.username, "
            + "for assignedToUserIdxno. Null when unassigned.", nullable = true)
    private String assignedSubscriberName;

    @Schema(description = "True when the CURRENT status is RETURNED. Not historical: an asset that was returned and "
            + "later re-installed reports false.")
    private Boolean returned;

    @Schema(description = "True when the CURRENT status is DAMAGED (not historical).")
    private Boolean damaged;

    @Schema(description = "True when the CURRENT status is SOLD (not historical).")
    private Boolean sold;

    // ---- additive fields -------------------------------------------------

    @Schema(description = "Asset tag (internal label). Unique, case-insensitive and whitespace-insensitive.",
            example = "CPE-0042")
    private String assetTag;

    @Schema(description = "Serial-number data quality (the asset tag is not judged). MISSING: no serial recorded. "
            + "PLACEHOLDER: the serial is a stand-in (matches the placeholder pattern: N/A, NONE, NULL, NIL, UNKNOWN, "
            + "TBD, TBA, PENDING, PLACEHOLDER, NO SERIAL, NOT AVAILABLE, runs of 0/X/?/-, or a PLACEHOLDER-/TEMP-/TMP-/"
            + "NOSERIAL-/UNKNOWN- prefix; or an operator flagged it). VERIFIED: a real serial, or an operator confirmed "
            + "it with an audited reason. Re-derived only when the serial changes.",
            allowableValues = {"VERIFIED", "PLACEHOLDER", "MISSING"})
    private String dataQuality;

    @Schema(description = "True when dataQuality is PLACEHOLDER or MISSING: the record needs an operator correction.")
    private Boolean needsCorrection;

    @DecimalString
    @Schema(type = "string", description = "max(costPrice - paidSoFar, 0), KES, scale 2.", example = "3000.00")
    private BigDecimal unpaidBalance;

    @Schema(description = "Acquisition date. Date-only, Africa/Nairobi calendar date.", nullable = true)
    private LocalDate acquiredAt;

    @Schema(description = "Last time the asset moved to INSTALLED. UTC instant. Null if never installed. "
            + "Approximate for assets installed before 2026-09-26 (first INSTALLED history row, else createdAt).",
            nullable = true)
    private Instant installedAt;

    @Schema(description = "Last modification time. UTC instant.")
    private Instant updatedAt;

    @Schema(description = "Owning company code. Tenant scope key.", nullable = true)
    private String companyId;

    @Schema(nullable = true)
    private String stationId;

    @Schema(description = "users.idxno of the assigned subscriber.", nullable = true)
    private Long assignedToUserIdxno;

    @Schema(description = "network_device.id this asset is.", nullable = true)
    private Long linkedNetworkDeviceId;

    @Schema(description = "network_routers.idxno this asset is.", nullable = true)
    private Long linkedNetworkRouterIdxno;

    @Schema(description = "customer_devices.idxno this asset is.", nullable = true)
    private Long linkedCustomerDeviceId;
}
