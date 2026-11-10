package com.ikonex.ibs_api.customer.entity;

import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "pppoe_subscriptions")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PppoeSubscription {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_idxno")
    private Long customerIdxno;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id")
    private PppoeAccount account;

    /** Owning company; filled by the database from the account, never by the application. */
    @Column(name = "tenant_id", insertable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "package_id", nullable = false)
    private UUID packageId;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "expiry_date", nullable = false)
    private LocalDate expiryDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private PppoeSubscriptionStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "is_active")
    private Boolean isActive = true;

    /** Set while a person has paused the subscription (status is then SUSPENDED). */
    @Column(name = "paused_at")
    private java.time.OffsetDateTime pausedAt;

    /** Set while paused when the pause names its end: resumed by itself then. */
    @Column(name = "resume_at")
    private java.time.OffsetDateTime resumeAt;

    /** Days the subscription had left when it was paused; given back when it is resumed. */
    @Column(name = "paused_remaining_days")
    private Integer pausedRemainingDays;

    @Builder.Default
    @Column(name = "pause_count", nullable = false)
    private Integer pauseCount = 0;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
