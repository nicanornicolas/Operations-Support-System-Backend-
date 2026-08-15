package com.ikonex.ibs_api.finance.writeoff.entity;

import com.ikonex.ibs_api.finance.writeoff.enums.WriteOffStatus;
import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "write_offs")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WriteOff {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private String reason;

    @Column(name = "account_code", nullable = false, length = 50)
    private String accountCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private WriteOffStatus status = WriteOffStatus.PENDING;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "processed_at")
    private LocalDateTime processedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = BusinessTime.nowEat();
    }
}
