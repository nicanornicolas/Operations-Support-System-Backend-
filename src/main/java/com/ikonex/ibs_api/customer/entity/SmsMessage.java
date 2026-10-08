package com.ikonex.ibs_api.customer.entity;

import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "sms_messages")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SmsMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_idxno")
    private Long customerIdxno;

    @Column(name = "phone_number", length = 20)
    private String phoneNumber;

    @Column(length = 10, nullable = false)
    @Builder.Default
    private String direction = "OUTBOUND";

    @Column(name = "template_code", length = 60)
    private String templateCode;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(length = 20, nullable = false)
    @Builder.Default
    private String status = "SENT";

    @Column(name = "sent_at", nullable = false, updatable = false)
    private LocalDateTime sentAt;

    @Column(name = "company_id", length = 50)
    private String companyId;

    // ── Delivery queue (V2026100705). status: QUEUED -> SENDING -> SENT | FAILED; EXPIRED ──
    // sent_at is when the row was queued; processed_at is when the provider last answered.

    @Column(nullable = false)
    @Builder.Default
    private Integer attempts = 0;

    @Column(name = "next_attempt_at")
    private java.time.OffsetDateTime nextAttemptAt;

    @Column(name = "processed_at")
    private java.time.OffsetDateTime processedAt;

    @Column(name = "provider_message_id", length = 100)
    private String providerMessageId;

    @Column(name = "provider_status", length = 60)
    private String providerStatus;

    @Column(name = "provider_cost", length = 40)
    private String providerCost;

    @Column(name = "last_error", length = 500)
    private String lastError;

    /** Same key + same company = same message; a second enqueue returns the first row. */
    @Column(name = "dedupe_key", length = 160)
    private String dedupeKey;

    @PrePersist
    protected void onCreate() {
        if (sentAt == null) {
            sentAt = BusinessTime.nowEat();
        }
    }
}