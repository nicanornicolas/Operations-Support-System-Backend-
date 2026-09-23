package com.ikonex.ibs_api.provisioning.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "NAS router list KPI totals")
public class NasRouterKpis {
    private Long totalCount;
    private Long onlineCount;
    private Long offlineCount;
    private Long healthyCount;
    private BigDecimal cpuAvg;
    private BigDecimal memoryAvg;
    private Long activeSessionsTotal;
}
