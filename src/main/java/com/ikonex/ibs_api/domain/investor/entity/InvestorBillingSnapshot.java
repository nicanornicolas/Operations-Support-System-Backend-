package com.ikonex.ibs_api.domain.investor.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "investor_billing_snapshots")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class InvestorBillingSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "snapshot_number", unique = true, nullable = false, length = 50)
    private String snapshotNumber;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "investor_id", nullable = false)
    private UUID investorId;

    @Column(name = "agreement_id", nullable = false)
    private UUID agreementId;

    @Column(name = "period_year_month", nullable = false, length = 7)
    private String periodYearMonth;

    @Column(name = "hotspot_gross_revenue", nullable = false, precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal hotspotGrossRevenue = BigDecimal.ZERO;

    @Column(name = "hotspot_maintenance_fee", nullable = false, precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal hotspotMaintenanceFee = BigDecimal.ZERO;

    @Column(name = "active_pppoe_subscribers", nullable = false)
    @Builder.Default
    private Integer activePppoeSubscribers = 0;

    @Column(name = "pppoe_maintenance_fee", nullable = false, precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal pppoeMaintenanceFee = BigDecimal.ZERO;

    @Column(name = "total_maintenance_due", nullable = false, precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal totalMaintenanceDue = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private SnapshotStatus status = SnapshotStatus.DRAFT;

    @Column(name = "finalized_at")
    private LocalDateTime finalizedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
