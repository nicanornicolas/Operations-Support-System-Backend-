package com.ikonex.ibs_api.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@Schema(description = "KPIs for currently connected subscriber sessions.")
public class LiveSessionKpisDTO {
    @Schema(description = "Total currently connected sessions in the full authorized query scope, not just the returned page.")
    private long currentlyConnected;
    @Schema(description = "Current PPPoE session count in the full authorized query scope.")
    private long pppoeCount;
    @Schema(description = "Current Hotspot session count in the full authorized query scope.")
    private long hotspotCount;

    @Schema(description = "Hotspot customers with a paid, unexpired session who are not online right now.")
    private long paidNotConnected;

    @Schema(description = "Sessions the router stopped reporting (missed 3 interim updates, no Stop) — router or CPE lost power/link.")
    private long lostContact;
    @Schema(description = "Lossless cumulative download bytes across the full authorized query scope. String encoded to avoid JavaScript precision loss.")
    private String downloadBytesTotal;
    @Schema(description = "Lossless cumulative upload bytes across the full authorized query scope. String encoded to avoid JavaScript precision loss.")
    private String uploadBytesTotal;
    @Schema(description = "Lossless cumulative upload plus download bytes across the full authorized query scope. String encoded to avoid JavaScript precision loss.")
    private String totalBytesTotal;
}
