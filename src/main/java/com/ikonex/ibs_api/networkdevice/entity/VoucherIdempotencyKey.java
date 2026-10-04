package com.ikonex.ibs_api.networkdevice.entity;

import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One Idempotency-Key claim for a voucher mint (V2026092620). Unique on
 * (companyId, endpoint, idempotencyKey).
 */
@Entity
@Table(name = "voucher_idempotency_keys")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VoucherIdempotencyKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false, length = 50)
    private String companyId;

    @Column(nullable = false, length = 40)
    private String endpoint;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "session_batch_id", length = 50)
    private String sessionBatchId;

    @Column(name = "finance_batch_id")
    private UUID financeBatchId;

    /** Africa/Nairobi wall clock, like every other timestamp column. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = BusinessTime.nowEat();
        }
    }
}
