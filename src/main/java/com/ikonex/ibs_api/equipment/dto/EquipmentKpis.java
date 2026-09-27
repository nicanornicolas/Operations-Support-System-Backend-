package com.ikonex.ibs_api.equipment.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Map;

/**
 * KPI totals. Every figure is computed over exactly the rows the list query matches
 * (same tenant scope, same status/type/search/dataQuality filters), ignoring only
 * pagination. So with no filters these are inventory-wide for the caller's company.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Equipment KPIs over the same tenant scope and filters as the list (pagination ignored). "
        + "Money is a KES decimal string at scale 2.")
public class EquipmentKpis {

    @Schema(description = "Number of matching assets (equals items.totalElements).")
    private Long totalAssets;

    @Schema(description = "Matching assets per type. Only types with at least one asset appear.")
    private Map<String, Long> byType;

    @Schema(description = "Matching assets per status. Only statuses with at least one asset appear.")
    private Map<String, Long> byStatus;

    @DecimalString
    @Schema(type = "string", description = "SUM(costPrice) of matching assets.", example = "125000.00")
    private BigDecimal totalCost;

    @DecimalString
    @Schema(type = "string", description = "SUM(paidSoFar) of matching assets.", example = "90000.00")
    private BigDecimal totalPaid;

    @DecimalString
    @Schema(type = "string", description = "SUM(max(costPrice - paidSoFar, 0)) of matching assets.", example = "35000.00")
    private BigDecimal totalUnpaid;

    @Schema(description = "Matching assets whose current status is INSTALLED and whose installedAt falls in the "
            + "current Africa/Nairobi calendar month.")
    private Long installedThisMonthCount;

    @Schema(description = "Matching assets whose current status is DAMAGED.")
    private Long damagedCount;

    @Schema(description = "Matching assets with dataQuality PLACEHOLDER or MISSING.")
    private Long needsCorrectionCount;
}
