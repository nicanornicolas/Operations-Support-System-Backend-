package com.ikonex.ibs_api.finance.reconciliation.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One day of M-Pesa money told as outcomes: what came in, who got connected, and
 * the short list of things someone must act on. The Safaricom pull comparison is
 * reported as a single status, not as per-payment noise.
 */
@Data
@Builder
@Schema(description = "Plain-language reconciliation of one Africa/Nairobi calendar day.")
public class ReconciliationDayResponse {

    private LocalDate date;

    @Schema(description = "Company scope; null = all companies (SYSADMIN).")
    private String companyId;

    private Story story;

    @Schema(description = "Only items that need a person to act. Empty = nothing to do.")
    private List<AttentionItem> attention;

    private SafaricomCheck safaricomCheck;

    private Instant generatedAt;

    @Data
    @Builder
    public static class Story {
        @DecimalString
        @Schema(description = "M-Pesa money posted to the ledger (account 1110) that day.", example = "3.00")
        private BigDecimal received;
        private long payments;
        @Schema(description = "Distinct payer phones.")
        private long customers;
        private long connected;
        private long connecting;
        private long notConnected;
        private long compensated;
        @Schema(description = "Number of attention items.")
        private long needsAttention;
        private String currency;
    }

    @Data
    @Builder
    public static class AttentionItem {
        @Schema(description = """
                PAID_NOT_CONNECTED    customer paid, never got online      -> ISSUE_VOUCHER
                LEDGER_NOT_POSTED     money confirmed, revenue not booked  -> POST_TO_LEDGER or ASSIGN_COMPANY
                CHARGED_NOT_RECORDED  M-Pesa charged, no payment matched   -> INVESTIGATE""")
        private String kind;
        @Schema(description = "ISSUE_VOUCHER | POST_TO_LEDGER | ASSIGN_COMPANY | INVESTIGATE")
        private String action;
        @Schema(description = "One sentence a person can act on.")
        private String reason;
        private Instant occurredAt;
        private UUID paymentId;
        private String phone;
        private String mpesaReceipt;
        @DecimalString
        private BigDecimal amount;
        private String packageName;
        private String routerName;
        private String voucherCode;
        @Schema(description = "Checkout request id, for charges with no matched payment.")
        private String checkoutRequestId;
    }

    @Data
    @Builder
    public static class SafaricomCheck {
        @Schema(description = """
                NOT_RUN      no sweep for this day
                CONFIRMED    Safaricom's list matches what IBS recorded
                UNAVAILABLE  Safaricom returned nothing although IBS recorded payments (Pull API not
                             registered for the shortcode) - a reporting gap, not missing money
                DIFFERENCES  Safaricom reported charges IBS cannot match (see attention items)""")
        private String status;
        private String explanation;
        private long safaricomTransactions;
        private long ibsPayments;
        private long differences;
        private Instant lastRunAt;
    }
}
