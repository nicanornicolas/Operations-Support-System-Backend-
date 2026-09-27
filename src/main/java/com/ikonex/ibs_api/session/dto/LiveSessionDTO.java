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

    // ── Hotspot identity chain (null for PPPoE / TV) ─────────────────────────
    @Schema(description = "hotspot_session.id — target of POST /api/v1/hotspot/sessions/{id}/disconnect.")
    private Long sessionId;

    @Schema(description = "Payer phone (hotspot) or customer phone (PPPoE).", example = "254725134318")
    private String phone;

    private String packageName;

    private String voucherCode;

    @Schema(description = "M-Pesa receipt of the purchase (or of the compensated purchase).", example = "UIR4T8DKZG")
    private String mpesaReceipt;

    private String amountPaid;

    @Schema(description = "RADIUS NAS address reporting the session.")
    private String nasIp;

    @Schema(description = "True when the router is accounting traffic for the session now; false = paid but not connected.")
    private boolean online;

    private Instant expiresAt;

    private Long minutesRemaining;

    @Schema(description = "Last time the router reported this session (accounting start/interim). Null = never connected.")
    private Instant lastSeenAt;
}
