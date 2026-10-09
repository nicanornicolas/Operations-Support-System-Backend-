package com.ikonex.ibs_api.finance.refund.entity;

import com.ikonex.ibs_api.finance.refund.enums.RefundStatus;
import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "refunds")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Refund {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** The registered customer, when the payer is one. A hotspot buyer usually is not. */
    @Column(name = "customer_id")
    private UUID customerId;

    @Column(name = "customer_idxno")
    private Long customerIdxno;

    /** HOTSPOT (trigger_payments) or PPPOE (pppoe_payments): the payment this refund reverses. */
    @Column(name = "payment_type", length = 20)
    private String paymentType;

    @Column(name = "payment_id")
    private UUID paymentId;

    /** HOTSPOT, TV or PPPOE, copied from the payment. */
    @Column(name = "service_type", length = 20)
    private String serviceType;

    /** network_device.id of the router the payment was made on, copied from the payment. */
    @Column(name = "router_id")
    private Long routerId;

    @Column(name = "requested_by", length = 100)
    private String requestedBy;

    @Column(name = "processed_by", length = 100)
    private String processedBy;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private RefundStatus status = RefundStatus.PENDING;

    @Column(name = "account_code", length = 50)
    private String accountCode;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "processed_at")
    private LocalDateTime processedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = BusinessTime.nowEat();
    }
}
