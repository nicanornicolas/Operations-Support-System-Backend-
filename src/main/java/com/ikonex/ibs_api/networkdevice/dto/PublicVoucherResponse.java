package com.ikonex.ibs_api.networkdevice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;

/**
 * What an anonymous captive-portal caller may learn about a voucher code
 * (GET /api/v1/hotspot/vouchers/{code}, POST /api/v1/hotspot/vouchers/activate).
 * No phone numbers, M-Pesa receipt, IP, tenant, batch or full MAC: voucher codes
 * are short enough to enumerate, so the answer must be useless to a scraper.
 */
@Data
@Builder
@Schema(description = "Public voucher status for the captive portal. Timestamps are UTC instants.")
public class PublicVoucherResponse {

    @Schema(description = "The code the caller submitted (normalized to upper case).")
    private String voucherCode;

    @Schema(description = "UNUSED | USED | EXPIRED | VOID | PENDING | FAILED")
    private String voucherState;

    @Schema(description = "PENDING | ACTIVE | EXPIRED | DISCONNECTED | REVOKED | FAILED")
    private String sessionStatus;

    @Schema(description = "Instant the voucher stops working. Minted vouchers: mint time + package duration.")
    private Instant expiresAt;

    @Schema(description = "Whole minutes left (Africa/Nairobi now); 0 unless ACTIVE.")
    private long minutesRemaining;

    private String packageName;

    @Schema(description = "e.g. \"1 Day\"")
    private String packageValidityLabel;

    @Schema(description = "e.g. \"5M/5M\"")
    private String packageSpeedLabel;

    @Schema(description = "Bound device MAC with the last three octets masked (AA:BB:CC:••:••:••); null while unbound.")
    private String maskedMacAddress;
    @Schema(description = "Only while sessionStatus is PENDING: what M-Pesa answered for the latest payment attempt, "
            + "or null while it has not answered. UNREACHABLE (the phone could not be reached) | CANCELLED "
            + "(dismissed on the phone) | NO_RESPONSE (prompt shown, PIN not entered in time) | INSUFFICIENT_FUNDS "
            + "| WRONG_PIN | FAILED (anything else). A category only: no phone number, amount or M-Pesa text.")
    private String paymentOutcome;
}
