package com.ikonex.ibs_api.equipment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Equipment asset audit history row")
public class EquipmentHistoryResponse {
    private Long historyId;
    private Long assetId;
    private String action;
    private String status;
    private String snapshot;
    private LocalDateTime createdAt;
}
