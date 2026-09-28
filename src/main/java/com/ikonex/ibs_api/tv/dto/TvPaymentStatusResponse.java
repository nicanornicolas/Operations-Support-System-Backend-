package com.ikonex.ibs_api.tv.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = """
        TV payment and provisioning status. Polling is read-only: it never queries M-Pesa, posts to the \
        ledger or provisions. Status stays available for as long as the payment row exists (no purge). \
        All timestamps are UTC ISO-8601 instants.""")
public class TvPaymentStatusResponse {

    private String transactionReference;

    @Schema(allowableValues = {"PENDING", "SETTLED", "FAILED", "TIMED_OUT"}, description = """
            Money state. PENDING: STK sent, awaiting the customer's PIN / M-Pesa result. SETTLED: M-Pesa \
            confirmed the payment; terminal, never changes again. FAILED: M-Pesa rejected or the customer \
            cancelled, or the STK push was not accepted; terminal unless a late M-Pesa confirmation arrives \
            (then SETTLED). TIMED_OUT: no result within the reconciliation window (35 min); becomes SETTLED \
            if M-Pesa later confirms.""")
    private String state;

    @Schema(allowableValues = {"NOT_APPLICABLE", "PENDING", "PROVISIONED", "RETRYING", "PARKED"}, description = """
            Entitlement state, meaningful once state=SETTLED (NOT_APPLICABLE before). PENDING: settled, first \
            attempt not finished. PROVISIONED: this payment's entitlement was granted (provisionedAt set). \
            RETRYING: an attempt failed; the automatic sweep keeps retrying. PARKED: automatic retries stopped \
            (device MAC missing, retry window or attempt cap exhausted); an operator must act, quote supportReference.""")
    private String provisioningState;

    @Schema(description = "When M-Pesa confirmed the payment; written once, never moves.", example = "2026-09-26T07:15:04Z")
    private Instant settledAt;

    @Schema(description = "M-Pesa result text or STK_NOT_ACCEPTED when state=FAILED.")
    private String failedReason;

    @Schema(description = "When THIS payment's entitlement was granted; null until then. SETTLED with null provisionedAt is a stable state.")
    private Instant provisionedAt;

    @Schema(description = "Cumulative provisioning attempts for this payment across the settlement listener and every retry sweep (not per cycle).")
    private Integer provisioningAttempts;

    @Schema(description = "Why provisioning is RETRYING/PARKED: DEVICE_MAC_MISSING, PROVISIONING_ERROR, RETRIES_EXHAUSTED.")
    private String provisioningFailureCode;

    @Schema(allowableValues = {"STK_OUTCOME_UNKNOWN", "UNDER_REVIEW"}, description = """
            Set only while state=PENDING needs attention. STK_OUTCOME_UNKNOWN: M-Pesa did not confirm whether \
            the prompt reached the phone (timeout / 5xx); the payment may still settle, so the client must NOT \
            tell the user that no money was taken and must not start a second payment. The backend links a \
            later M-Pesa confirmation automatically when it matches exactly one payment (same payer, same \
            amount, within tv.orphan-match.window-minutes); UNDER_REVIEW: a confirmation matched ambiguously and \
            support must resolve it. Quote supportReference in both cases.""")
    private String pendingReason;

    @Schema(description = "Quote to support for SETTLED payments that are not PROVISIONED, or PENDING payments with a pendingReason. Equals the transaction reference.")
    private String supportReference;

    @Schema(description = "M-Pesa receipt once settled.")
    private String mpesaReceipt;

    @DecimalString
    @Schema(type = "string", description = "Charged amount, decimal string scale 2.", example = "1500.00")
    private BigDecimal amount;

    @Schema(example = "KES")
    private String currency;

    @Schema(description = "Current expiry of the entitlement this payment granted or extended.")
    private Instant tvEntitlementExpiresAt;
}
