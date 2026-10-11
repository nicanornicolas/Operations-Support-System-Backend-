package com.ikonex.ibs_api.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@Schema(description = "KPIs over every live session in the resolved scope (company and station filters), "
        + "independent of pagination: they never describe only the returned page.")
public class LiveSessionKpisDTO {
    @Schema(description = "Sessions in scope the router is reporting now (pppoe + hotspot + tv). "
            + "Excludes paidNotConnected and lostContact rows, which are still listed in sessions.")
    private long currentlyConnected;
    @Schema(description = "PPPoE sessions in scope.")
    private long pppoeCount;
    @Schema(description = "Hotspot sessions in scope.")
    private long hotspotCount;
    @Schema(description = "TV MAB sessions in scope. pppoeCount + hotspotCount + tvCount = currentlyConnected.")
    private long tvCount;
    @Schema(description = "Hotspot customers with a paid, unexpired session whom the router has never reported: "
            + "they paid and did not get connected. Not included in currentlyConnected.")
    private long paidNotConnected;

    @Schema(description = "Sessions the router stopped reporting (missed 3 interim updates, no Stop) — router or CPE lost power/link.")
    private long lostContact;

    @Schema(description = "Hotspot customers with a paid, unexpired package who were connected and are not now: "
            + "the router reported a stop. They can come back without paying. Not included in currentlyConnected.")
    private long offline;
    @Schema(description = "Sessions in scope whose byte counters have not been reported yet. They contribute nothing "
            + "to the byte totals below, so a non-zero value means the totals are a lower bound.")
    private long sessionsWithoutCounters;
    @Schema(description = "Sum of reported download bytes in scope, decimal integer string.", example = "0")
    private String downloadBytesTotal;
    @Schema(description = "Sum of reported upload bytes in scope, decimal integer string.", example = "0")
    private String uploadBytesTotal;
    @Schema(description = "downloadBytesTotal + uploadBytesTotal, decimal integer string.", example = "0")
    private String totalBytesTotal;
}
