package com.ikonex.ibs_api.equipment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Page;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Paged equipment list. kpis cover the same tenant scope and filters as items, ignoring pagination.")
public class EquipmentListResponse {
    private EquipmentKpis kpis;
    private Page<AssetItemResponse> items;
}
