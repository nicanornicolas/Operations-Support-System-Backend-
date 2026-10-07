package com.ikonex.ibs_api.domain.session.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@Table(name = "network_outages")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NetworkOutage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** network_routers.idxno of the router that went down. */
    @Column(name = "router_idxno", nullable = false)
    private Long routerIdxno;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private OutageStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "policy", nullable = false)
    private OutagePolicy policy;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime nowEat = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
        this.createdAt = nowEat;
        this.updatedAt = nowEat;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
    }
}
