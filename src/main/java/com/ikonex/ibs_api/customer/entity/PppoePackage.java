package com.ikonex.ibs_api.customer.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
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

    @Column(nullable = false, unique = true, length = 100)
    private String name;

    @Column(name = "upload_speed", nullable = false)
    private Long uploadSpeed;

    @Column(name = "download_speed", nullable = false)
    private Long downloadSpeed;

    @Column(name = "duration_days", nullable = false)
    private Integer durationDays;

    @Column(name = "mikrotik_rate_limit", length = 100)
    private String mikrotikRateLimit;

    @Column(name = "max_devices", nullable = false)
    private Integer maxDevices = 1;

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
