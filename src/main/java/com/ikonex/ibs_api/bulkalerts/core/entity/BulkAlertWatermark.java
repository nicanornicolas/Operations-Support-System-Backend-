package com.ikonex.ibs_api.bulkalerts.core.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Last record a watcher has processed, so each record triggers once and old data is never back-filled. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "bulk_alert_watermarks")
public class BulkAlertWatermark {

    @Id
    @Column(name = "source_code", length = 50)
    private String sourceCode;

    @Column(name = "last_seen_at", nullable = false)
    private LocalDateTime lastSeenAt;

    @Column(name = "last_seen_id", length = 100)
    private String lastSeenId;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public BulkAlertWatermark(String sourceCode, LocalDateTime lastSeenAt) {
        this.sourceCode = sourceCode;
        this.lastSeenAt = lastSeenAt;
        this.updatedAt = LocalDateTime.now();
    }
}
