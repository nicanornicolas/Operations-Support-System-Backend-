package com.ikonex.ibs_api.session.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.time.LocalDate;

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
    @Schema(description = "Cumulative download bytes for this session since it started (not an interval delta), as a "
            + "decimal integer string of bytes. RADIUS values are 64-bit and rollover-corrected "
            + "(gigawords * 2^32 + octets). \"0\" means the source reported zero traffic. null means the source has "
            + "not reported a counter yet (RADIUS Start without an Interim-Update, or a hotspot session whose "
            + "counters are both 0 with no RADIUS accounting record); see countersAvailable.", example = "8589934597", nullable = true)
    private String downloadBytes;
    @Schema(description = "Cumulative upload bytes; same rules as downloadBytes.", example = "1048576", nullable = true)
    private String uploadBytes;
    @Schema(description = "false when either byte counter is null (not yet reported). Render \"—\" (or the "
            + "unavailable placeholder of your design system) for a null downloadBytes/uploadBytes and never for 0: "
            + "the backend deliberately distinguishes \"no data yet\" from a reported zero, and substituting 0 "
            + "misreports an unreported session as a session that transferred nothing.")
    private boolean countersAvailable;
    @Schema(description = "Online duration formatted as Xd Yh Zm.")
    private String onlineDurationFormatted;
    @Schema(description = "Connection start as a UTC ISO-8601 instant.", example = "2026-09-26T07:12:00Z", nullable = true)
    private Instant connectedAt;
    @Schema(description = "Date-only business expiry (Africa/Nairobi calendar date). PPPoE: active subscription "
            + "expiry. Hotspot: the calendar date of expiresAt in Nairobi.", example = "2026-10-01", nullable = true)
    private LocalDate expiryDate;
    @Schema(description = "Exact hotspot session expiry as a UTC ISO-8601 instant. null for PPPoE and TV.", nullable = true)
    private Instant expiresAt;
    @Schema(description = "Expiry relative text computed against today's Nairobi date.")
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

    private Long minutesRemaining;

    @Schema(description = "Last time the router reported this session (accounting start/interim). Null = never connected.")
    private Instant lastSeenAt;

    @Schema(description = "When the router last reported a stop for a paid, unexpired purchase that is not "
            + "connected now. Null unless connectionState is OFFLINE.")
    private Instant offlineSince;

    @Schema(description = "ONLINE (the router is reporting it) | LOST_CONTACT (open on the router, which stopped "
            + "reporting) | OFFLINE (was connected, the router reported a stop, the package is still valid) | "
            + "PAID_NOT_CONNECTED (paid and never seen by the router).",
            allowableValues = {"ONLINE", "LOST_CONTACT", "OFFLINE", "PAID_NOT_CONNECTED"})
    private String connectionState;
}
