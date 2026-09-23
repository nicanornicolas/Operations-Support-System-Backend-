package com.ikonex.ibs_api.domain.reconciliation.entity;

import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "service_orders")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ServiceOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_number", unique = true, nullable = false, length = 50)
    private String orderNumber;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Column(name = "package_id")
    private Long packageId;

    @Column(name = "pppoe_package_id")
    private UUID pppoePackageId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 2)
    private java.math.BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 10)
    @Builder.Default
    private String currency = "KES";

    @Enumerated(EnumType.STRING)
    @Column(name = "service_type", nullable = false, length = 20)
    private ServiceType serviceType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    @Builder.Default
    private ServiceOrderStatus status = ServiceOrderStatus.PAYMENT_PENDING;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "station_id")
    private Long stationId;

    @Column(name = "router_id")
    private Long routerId;

    /**
     * Server-generated RADIUS provisioning secret. Generated at settlement time
     * via {@link java.security.SecureRandom} and surfaced to the customer through
     * an authenticated channel — never derived from externally observable fields
     * (mpesaReceiptNumber, orderNumber) which are visible in SMS / receipts.
     */
    @Column(name = "provisioning_secret", length = 64)
    private String provisioningSecret;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = BusinessTime.nowEat();
        this.updatedAt = BusinessTime.nowEat();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = BusinessTime.nowEat();
    }
}
