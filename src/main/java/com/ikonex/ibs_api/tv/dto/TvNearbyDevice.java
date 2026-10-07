package com.ikonex.ibs_api.tv.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "A device currently connected to the caller's hotspot router, for the TV picker.")
public class TvNearbyDevice {

    @Schema(description = "Name the device announced on the network; \"home-device\" when it sent none.", example = "Samsung-TV")
    private String hostname;

    @Schema(description = "MAC with the middle hidden; enough to match against the TV's settings screen.", example = "7C:27:BC:••:••:9A")
    private String maskedMac;

    @Schema(description = "Send as deviceToken to POST /api/v1/tv/devices/verify instead of macAddress. Valid 15 minutes.")
    private String deviceToken;
}
