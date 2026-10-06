package com.ikonex.ibs_api.customer.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "pppoe_packages")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PppoePackage {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** Owning company (blueprint D-13). Set once at creation; a package never moves between companies. */
    @Column(name = "tenant_id", updatable = false)
    private UUID tenantId;

    /** Unique within the company (uq_pppoe_packages_tenant_name), not across the platform. */
    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "upload_speed", nullable = false)
    private Long uploadSpeed;

    @Column(name = "download_speed", nullable = false)
    private Long downloadSpeed;

    @Column(name = "duration_days", nullable = false)
    private Integer durationDays;

    @Column(name = "mikrotik_rate_limit", length = 100)
    private String mikrotikRateLimit;

    @Column(name = "price", precision = 19, scale = 2)
    private BigDecimal price;

    @Column(name = "max_devices", nullable = false)
    private Integer maxDevices = 1;

    // RADIUS quota/policy columns (V2026080302). Pushed into radcheck/radreply at provisioning.
    @Column(name = "idle_timeout_seconds")
    private Integer idleTimeoutSeconds;

    @Column(name = "acct_interim_interval_seconds")
    private Integer acctInterimIntervalSeconds;

    @Column(name = "data_cap_mb")
    private Long dataCapMb;

    @Column(name = "login_time_window", length = 100)
    private String loginTimeWindow;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "is_active")
    private Boolean isActive = true;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (maxDevices == null || maxDevices < 1) {
            maxDevices = 1;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
