package com.ikonex.ibs_api.bulkalerts.core.entity;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * One message to one recipient on one channel. Rows are written PENDING and
 * the DeliveryWorker sends them, so this table is both the history and the queue.
 * {@code message} is what an admin may see (secrets masked); {@code bodyEncrypted}
 * carries the real body of sensitive messages (OTP) until it is sent, then is cleared.
 */
@Getter
@Setter
@Entity
@Table(name = "bulk_alert_logs")
public class BulkAlertLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(name = "tenant_id", length = 50)
    private String tenantId;

    @Column(name = "alert_id")
    private Long alertId;

    @Column(name = "batch_id")
    private Long batchId;

    @Column(name = "alert_type_code", nullable = false, length = 50)
    private String alertTypeCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AlertChannel channel;

    @Column(name = "setup_id")
    private Long setupId;

    @Column(nullable = false, length = 150)
    private String recipient;

    @Column(name = "recipient_name", length = 150)
    private String recipientName;

    @Column(name = "recipient_user_ref", length = 100)
    private String recipientUserRef;

    @Column(length = 255)
    private String subject;

    private String message;

    @Column(name = "body_encrypted")
    private String bodyEncrypted;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryStatus status = DeliveryStatus.PENDING;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 3;

    @Column(name = "next_attempt_at", nullable = false)
    private LocalDateTime nextAttemptAt;

    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;

    @Column(length = 30)
    private String provider;

    @Column(name = "provider_message_id", length = 100)
    private String providerMessageId;

    @Column(name = "provider_response")
    private String providerResponse;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(precision = 10, scale = 2)
    private BigDecimal cost;

    @Column(name = "reference_type", length = 50)
    private String referenceType;

    @Column(name = "reference_id", length = 100)
    private String referenceId;

    @Column(name = "idempotency_key", length = 160)
    private String idempotencyKey;

    @Column(name = "read_at")
    private LocalDateTime readAt;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (nextAttemptAt == null) {
            nextAttemptAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
