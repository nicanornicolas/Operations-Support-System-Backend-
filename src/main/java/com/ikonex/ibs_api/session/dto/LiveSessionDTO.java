package com.ikonex.ibs_api.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;

@Data
@Builder
@Schema(description = "One currently connected PPPoE, Hotspot, or TV MAB session.")
public class LiveSessionDTO {
    @Schema(description = "Subscriber account code or voucher code.", example = "CUST001")
    private String subscriberCode;
    @Schema(description = "Subscriber display name.", example = "Jane Doe")
    private String subscriberName;
    @Schema(description = "Access protocol.", example = "PPPoE", allowableValues = {"PPPoE", "Hotspot", "TV_MAB"})
    private String protocol;
    @Schema(description = "Client MAC address.")
    private String deviceMac;
    @Schema(description = "Assigned IP address.")
    private String assignedIp;
    @Schema(description = "Serving router name.")
    private String routerName;
    @Schema(description = "Serving router management IP.")
    private String routerManagementIp;
    @Schema(description = "Lossless cumulative download bytes from RADIUS output octets/gigawords or hotspot session counters. String encoded to avoid JavaScript precision loss. Zero means an observed real counter value of zero, not backend unavailability.")
    private String downloadBytes;
    @Schema(description = "Lossless cumulative upload bytes from RADIUS input octets/gigawords or hotspot session counters. String encoded to avoid JavaScript precision loss. Zero means an observed real counter value of zero, not backend unavailability.")
    private String uploadBytes;
    @Schema(description = "Online duration formatted as Xd Yh Zm.")
    private String onlineDurationFormatted;
    @Schema(description = "Connection start time in ISO-8601 instant format.")
    private Instant connectedAt;
    @Schema(description = "Expiry relative text.")
    private String expiryFormatted;
}
