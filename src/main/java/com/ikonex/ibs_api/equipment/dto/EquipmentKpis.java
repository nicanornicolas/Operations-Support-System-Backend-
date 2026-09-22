package com.ikonex.ibs_api.equipment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Equipment inventory KPI totals")
public class EquipmentKpis {
    private Long totalAssets;
    private Map<String, Long> byType;
    private Map<String, Long> byStatus;
    private BigDecimal totalCost;
    private BigDecimal totalUnpaid;
    private Long installedThisMonthCount;
    private Long damagedCount;
}
