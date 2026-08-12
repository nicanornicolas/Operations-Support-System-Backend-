package com.ikonex.ibs_api.domain.session.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@Table(name = "session_accounting_policies")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SessionAccountingPolicy {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "outage_policy", nullable = false)
    private OutagePolicy outagePolicy;

    @Column(name = "credit_percentage", nullable = false)
    private Integer creditPercentage;

    @Column(name = "minimum_outage_minutes", nullable = false)
    private Integer minimumOutageMinutes;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime nowEat = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
        this.createdAt = nowEat;
        this.updatedAt = nowEat;
        if (this.isActive == null) this.isActive = true;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
    }
}
