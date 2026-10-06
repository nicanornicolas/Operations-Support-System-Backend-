package com.ikonex.ibs_api.customer.entity;

import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "pppoe_payments")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PppoePayment {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    /** Owning company; filled by the database from the subscription, never by the application. */
    @Column(name = "tenant_id", insertable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "customer_idxno")
    private Long customerIdxno;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id")
    private PppoeAccount account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "subscription_id")
    private PppoeSubscription subscription;

    @Column(name = "phone_number", length = 20)
    private String phoneNumber;

    @Column(name = "mpesa_receipt", unique = true, length = 100)
    private String mpesaReceipt;

    @Column(name = "checkout_request_id", unique = true, length = 100)
    private String checkoutRequestId;

    @Builder.Default
    @Column(name = "payment_channel", nullable = false, length = 30)
    private String paymentChannel = "Other";

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private PppoePaymentStatus status;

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
        normalizePaymentChannel();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
        normalizePaymentChannel();
    }

    private void normalizePaymentChannel() {
        if (paymentChannel == null || paymentChannel.isBlank()) {
            paymentChannel = (mpesaReceipt != null || checkoutRequestId != null) ? "M-Pesa" : "Other";
        }
    }
}
