package com.ikonex.ibs_api.domain.investor.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "revenue_share_rules")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RevenueShareRule {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "agreement_id", nullable = false)
    private UUID agreementId;

    @Enumerated(EnumType.STRING)
    @Column(name = "service_type", nullable = false, length = 20)
    private RevenueShareServiceType serviceType;

    @Enumerated(EnumType.STRING)
    @Column(name = "calculation_basis", nullable = false, length = 40)
    private CalculationBasis calculationBasis;

    @Column(name = "rate_value", nullable = false, precision = 19, scale = 4)
    private BigDecimal rateValue;

    @Column(name = "currency", nullable = false, length = 10)
    @Builder.Default
    private String currency = "KES";

    @Column(name = "is_active")
    @Builder.Default
    private Boolean isActive = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
