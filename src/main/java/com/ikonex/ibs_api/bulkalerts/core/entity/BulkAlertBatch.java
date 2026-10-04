package com.ikonex.ibs_api.bulkalerts.core.entity;

import com.ikonex.ibs_api.bulkalerts.core.domain.BatchStatus;
import com.ikonex.ibs_api.bulkalerts.core.domain.TriggerSource;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** One send run of an alert (a campaign send or a scheduled run) with progress counters. */
@Getter
@Setter
@Entity
@Table(name = "bulk_alert_batches")
public class BulkAlertBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(name = "tenant_id", length = 50)
    private String tenantId;

    @Column(name = "alert_id")
    private Long alertId;

    @Column(name = "batch_no", nullable = false, unique = true, length = 40)
    private String batchNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_source", nullable = false, length = 20)
    private TriggerSource triggerSource;

    @Column(name = "total_recipients", nullable = false)
    private int totalRecipients;

    @Column(name = "sent_count", nullable = false)
    private int sentCount;

    @Column(name = "failed_count", nullable = false)
    private int failedCount;

    @Column(name = "skipped_count", nullable = false)
    private int skippedCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BatchStatus status = BatchStatus.QUEUED;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
