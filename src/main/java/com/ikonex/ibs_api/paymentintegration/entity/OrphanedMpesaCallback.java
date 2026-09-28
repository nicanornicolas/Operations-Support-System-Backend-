package com.ikonex.ibs_api.paymentintegration.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A callback that could not be correlated to a local payment record. */
@Entity
@Table(name = "orphaned_mpesa_callbacks")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrphanedMpesaCallback {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "checkout_request_id", nullable = false, unique = true, length = 100)
    private String checkoutRequestId;

    @Column(name = "result_code")
    private Integer resultCode;

    @Column(name = "result_desc", length = 500)
    private String resultDesc;

    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;

    // V2026092612: evidence needed to match the callback to a TV payment whose STK
    // outcome was unknown (no checkout id was ever stored).

    /** Normalized payer MSISDN from CallbackMetadata.PhoneNumber. */
    @Column(name = "payer_phone", length = 20)
    private String payerPhone;

    @Column(name = "amount", precision = 19, scale = 2)
    private java.math.BigDecimal amount;

    @Column(name = "mpesa_receipt", length = 100)
    private String mpesaReceipt;

    /** NULL = unmatched, AUTO_LINKED, AMBIGUOUS (needs support). */
    @Column(name = "match_state", length = 20)
    private String matchState;

    @Column(name = "matched_payment_id")
    private java.util.UUID matchedPaymentId;
}
