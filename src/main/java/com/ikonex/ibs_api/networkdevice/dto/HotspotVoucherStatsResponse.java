package com.ikonex.ibs_api.networkdevice.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class HotspotVoucherStatsResponse {
    private long totalVoucherCodes;
    private long usedCodes;
    private long unusedCodes;
    private long batches;
    private long redemptionRatePercent;
}
