package com.ikonex.ibs_api.domain.reconciliation.entity;

import com.ikonex.ibs_api.common.util.BusinessTime;
import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "payment_gateway_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentGatewayEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "provider", nullable = false, length = 30)
    @Builder.Default
    private String provider = "MPESA";

    @Column(name = "merchant_request_id", length = 100)
    private String merchantRequestId;

    @Column(name = "checkout_request_id", length = 100)
    private String checkoutRequestId;

    @Column(name = "result_code")
    private Integer resultCode;

    @Column(name = "result_description", length = 1000)
    private String resultDescription;

    @Column(name = "receipt_number", length = 100)
    private String receiptNumber;

    @Column(name = "amount", precision = 19, scale = 2)
    private java.math.BigDecimal amount;

    @Column(name = "phone_number", length = 30)
    private String phoneNumber;

    @Column(name = "transaction_date")
    private LocalDateTime transactionDate;

    @Column(name = "raw_payload", nullable = false, columnDefinition = "TEXT")
    private String rawPayload;

    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;

    @PrePersist
    protected void onCreate() {
        this.receivedAt = BusinessTime.nowEat();
    }
}
