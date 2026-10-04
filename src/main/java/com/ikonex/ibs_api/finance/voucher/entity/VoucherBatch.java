package com.ikonex.ibs_api.finance.voucher.entity;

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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "voucher_batches")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VoucherBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "batch_number", nullable = false, unique = true, length = 50)
    private String batchNumber;

    @Column(name = "company_id", nullable = false, length = 50)
    private String companyId;

    /** Station the batch's router belongs to (V2026092620). */
    @Column(name = "station_id", length = 50)
    private String stationId;

    /**
     * hotspot_session.voucher_batch_id of the vouchers this ledger row minted
     * (V2026092620). NULL for batches minted before the linkage existed.
     */
    @Column(name = "session_batch_id", length = 50)
    private String sessionBatchId;

    @Column(name = "package_id", nullable = false)
    private Long packageId;

    @Column(name = "package_name", nullable = false, length = 100)
    private String packageName;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "total_value", nullable = false, precision = 19, scale = 2)
    private BigDecimal totalValue;

    @Column(name = "code_prefix", length = 10)
    private String codePrefix;

    @Column(name = "code_length")
    private Integer codeLength = 8;

    @Column(nullable = false, length = 20)
    private String channel = "CASH";

    @Column(nullable = false, length = 30)
    private String status = "ACTIVE";

    @Column(name = "created_by_username", nullable = false, length = 100)
    private String createdByUsername;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (channel == null || channel.isBlank()) {
            channel = "CASH";
        }
        if (status == null || status.isBlank()) {
            status = "ACTIVE";
        }
        if (codeLength == null) {
            codeLength = 8;
        }
        createdAt = BusinessTime.nowEat();
    }
}