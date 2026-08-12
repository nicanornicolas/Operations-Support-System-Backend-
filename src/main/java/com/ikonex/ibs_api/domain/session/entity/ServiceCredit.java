package com.ikonex.ibs_api.domain.session.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@Table(name = "service_credits")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ServiceCredit {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "outage_id")
    private UUID outageId;

    @Column(name = "credit_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal creditAmount;

    @Column(name = "credit_reason", length = 500)
    private String creditReason;

    @Column(name = "applied", nullable = false)
    private Boolean applied;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime nowEat = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
        this.createdAt = nowEat;
        this.updatedAt = nowEat;
        if (this.applied == null) this.applied = false;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
    }
}
