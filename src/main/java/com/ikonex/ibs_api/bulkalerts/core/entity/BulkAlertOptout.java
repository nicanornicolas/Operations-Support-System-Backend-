package com.ikonex.ibs_api.bulkalerts.core.entity;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** A recipient who opted out of MARKETING messages from one tenant. Transactional alerts ignore this. */
@Getter
@Setter
@Entity
@Table(name = "bulk_alert_optouts")
public class BulkAlertOptout {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(name = "tenant_id", nullable = false, length = 50)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AlertChannel channel;

    /** Normalised phone (2547XXXXXXXX) or lower-case email. */
    @Column(nullable = false, length = 150)
    private String recipient;

    @Column(length = 255)
    private String reason;

    @Column(name = "opted_out_at", nullable = false)
    private LocalDateTime optedOutAt;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @PrePersist
    void onCreate() {
        if (optedOutAt == null) {
            optedOutAt = LocalDateTime.now();
        }
    }
}
