package com.ikonex.ibs_api.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@Schema(description = "KPIs for currently connected subscriber sessions.")
public class LiveSessionKpisDTO {
    @Schema(description = "Total currently connected sessions.")
    private long currentlyConnected;
    @Schema(description = "Current PPPoE session count.")
    private long pppoeCount;
    @Schema(description = "Current Hotspot session count.")
    private long hotspotCount;
    @Schema(description = "Total download bytes.")
    private long downloadBytesTotal;
    @Schema(description = "Total upload bytes.")
    private long uploadBytesTotal;
    @Schema(description = "Total upload plus download bytes.")
    private long totalBytesTotal;
}
