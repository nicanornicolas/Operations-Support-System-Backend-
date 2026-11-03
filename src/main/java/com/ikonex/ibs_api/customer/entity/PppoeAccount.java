package com.ikonex.ibs_api.customer.entity;

import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "pppoe_accounts")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PppoeAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_idxno")
    private Long customerIdxno;

    @Column(nullable = false, unique = true, length = 100)
    private String username;

    /**
     * Short, stable number the customer pays to (paybill "Account Number") and renews with:
     * company letters + customer number, e.g. BDK0069. Set once; a username change keeps it.
     */
    @Column(name = "account_number", length = 20, updatable = false)
    private String accountNumber;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "router_id")
    private UUID routerId;

    @Column(name = "network_device_id")
    private Long networkDeviceId;

    @Column(name = "router_ip", nullable = false, length = 100)
    private String routerIp;

    @Column(name = "physical_location", nullable = false, length = 255)
    private String physicalLocation;

    @Column(name = "router_username", length = 100)
    private String routerUsername;

    @Column(name = "router_password_encrypted", columnDefinition = "TEXT")
    private String routerPasswordEncrypted;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private PppoeAccountStatus status;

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
    }

    @Column(name = "station_id")
    private Long stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "disconnect_attempted_at")
    private LocalDateTime disconnectAttemptedAt;

    @Column(name = "disconnect_confirmed_at")
    private LocalDateTime disconnectConfirmedAt;

    @Column(name = "disconnect_attempt_count")
    @Builder.Default
    private Integer disconnectAttemptCount = 0;

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
