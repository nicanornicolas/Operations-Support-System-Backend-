package com.ikonex.ibs_api.equipment.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Equipment asset audit history row. Rows written before 2026-09-26 have null operator, "
        + "changeTypes and changes.")
public class EquipmentHistoryResponse {
    private Long historyId;
    private Long assetId;

    @Schema(description = "Primary change type. Precedence when a write touches several categories: "
            + "DATA_QUALITY_CORRECTION > FINANCIAL_CHANGE > ASSIGNMENT_CHANGE > STATUS_CHANGE > UPDATE. "
            + "CREATE for the creating write. Legacy rows: CREATE or UPDATE.",
            allowableValues = {"CREATE", "DATA_QUALITY_CORRECTION", "FINANCIAL_CHANGE", "ASSIGNMENT_CHANGE",
                    "STATUS_CHANGE", "UPDATE"})
    private String action;

    @Schema(description = "Asset status after this write.")
    private String status;

    @Schema(description = "Full asset row after this write, as a JSON string (to_jsonb of asset_item).")
    private String snapshot;

    @Schema(description = "Username of the authenticated operator who made the change.", nullable = true)
    private String operator;

    @Schema(description = "Every category this write touched. FINANCIAL_CHANGE: costPrice/paidSoFar. "
            + "ASSIGNMENT_CHANGE: assignedToUserIdxno, linked* ids, companyId, stationId. STATUS_CHANGE: status. "
            + "DATA_QUALITY_CORRECTION: dataQuality moved from PLACEHOLDER/MISSING to VERIFIED. UPDATE: anything else.",
            nullable = true)
    private List<String> changeTypes;

    @Schema(description = "Field-level diff {field: {from, to}} using API field names. Money as KES decimal strings. "
            + "On CREATE, from is null for every field.", nullable = true,
            example = "{\"paidSoFar\":{\"from\":\"1500.00\",\"to\":\"3000.00\"}}")
    private JsonNode changes;

    @Schema(description = "Operator's reason for the change, if given. Always present on a VERIFIED override of a "
            + "placeholder-looking serial.", nullable = true)
    private String reason;

    @Schema(description = "When the change was written. UTC instant.")
    private Instant createdAt;
}
