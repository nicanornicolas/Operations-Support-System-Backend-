package com.ikonex.ibs_api.domain.entitlement.entity;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "service_entitlements")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ServiceEntitlement {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "entitlement_code", nullable = false, unique = true, length = 50)
    private String entitlementCode;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Column(name = "service_order_id", nullable = false)
    private UUID serviceOrderId;

    @Column(name = "package_id")
    private Long packageId;

    @Column(name = "pppoe_package_id")
    private UUID pppoePackageId;

    @Enumerated(EnumType.STRING)
    @Column(name = "service_type", nullable = false, length = 20)
    private ServiceType serviceType;

    @Builder.Default
    @Column(name = "device_class", length = 20)
    private String deviceClass = "PHONE";

    @Column(name = "router_id", nullable = false)
    private Long routerId;

    @Column(name = "station_id")
    private Long stationId;

    @Column(name = "mac_address", length = 30)
    private String macAddress;

    @Column(name = "ip_address", length = 50)
    private String ipAddress;

    @Column(name = "starts_at", nullable = false)
    private LocalDateTime startsAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Builder.Default
    @Column(name = "total_quota_bytes")
    private Long totalQuotaBytes = 0L;

    @Builder.Default
    @Column(name = "used_quota_bytes")
    private Long usedQuotaBytes = 0L;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private EntitlementStatus status = EntitlementStatus.AUTHORIZED;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    /** Set while customer care has paused this access (status SUSPENDED). */
    @Column(name = "paused_at")
    private java.time.OffsetDateTime pausedAt;

    /** Set while paused when the pause names its end: resumed by itself then. */
    @Column(name = "resume_at")
    private java.time.OffsetDateTime resumeAt;

    /** Time given back on resume; null unless paused. */
    @Column(name = "paused_remaining_seconds")
    private Long pausedRemainingSeconds;

    /** Paused by staff with Deactivate (not one of the customer's pauses); Activate clears it. */
    @Builder.Default
    @Column(name = "deactivated", nullable = false)
    private Boolean deactivated = false;

    @Builder.Default
    @Column(name = "pause_count", nullable = false)
    private Integer pauseCount = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = BusinessTime.nowEat();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.status == null) this.status = EntitlementStatus.AUTHORIZED;
        if (this.deviceClass == null) this.deviceClass = "PHONE";
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = BusinessTime.nowEat();
    }
}
