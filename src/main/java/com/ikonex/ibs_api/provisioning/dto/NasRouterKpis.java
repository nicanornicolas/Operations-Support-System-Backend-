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
@Schema(description = "NAS router KPIs, derived from each row's status. Invariant: healthyCount + degradedCount + "
        + "offlineCount + notProvisionedCount = totalCount, and onlineCount = healthyCount + degradedCount.")
public class NasRouterKpis {
    private Long totalCount;
    @Schema(description = "Rows with status ONLINE or DEGRADED: provisioned and serving traffic.")
    private Long onlineCount;
    @Schema(description = "Rows with status OFFLINE. NOT_PROVISIONED rows are not counted here.")
    private Long offlineCount;
    @Schema(description = "Rows with status ONLINE.")
    private Long healthyCount;
    @Schema(description = "Rows with status DEGRADED.")
    private Long degradedCount;
    @Schema(description = "Rows with status NOT_PROVISIONED.")
    private Long notProvisionedCount;
    @Schema(description = "Mean CPU % over rows that have telemetry; null when no row has telemetry.", nullable = true)
    private BigDecimal cpuAvg;
    @Schema(description = "Mean memory-used % over rows that have telemetry; null when none.", nullable = true)
    private BigDecimal memoryAvg;
    @Schema(description = "Rows with LIVE or STALE telemetry, i.e. the denominator of cpuAvg and memoryAvg.")
    private Long rowsWithTelemetry;
    private Long activeSessionsTotal;
}
