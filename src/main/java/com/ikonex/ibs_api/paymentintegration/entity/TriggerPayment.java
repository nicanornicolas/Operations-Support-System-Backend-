package com.ikonex.ibs_api.paymentintegration.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@Table(name = "trigger_payments")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TriggerPayment {

    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    // UUID surrogate (V2026080300). PK stays idxno for backward compatibility; this
    // stable UUID is the ledger's account_postings.source_id for hotspot receipts.
    

    @Column(name = "package_id")
    private Integer packageId;

    @Column(name = "package_uuid")
    private UUID packageUuid;

    @Column(name = "datecreated")
    private LocalDateTime datecreated;

    @Column(name = "paymentmode", length = 50)
    private String paymentmode;

    @Column(name = "customer_number", length = 100)
    private String customerNumber;

    @Column(name = "issuccessfull")
    private Boolean issuccessfull;

    @Column(name = "voucher_code", length = 20)
    private String voucherCode;

    @Column(name = "session_id")
    private Long sessionId;

    @Column(name = "checkout_request_id", length = 100)
    private String checkoutRequestId;

    @Column(name = "transaction_reference", length = 100)
    private String transactionReference;

    @Column(name = "mac_address", length = 30)
    private String macAddress;

    @Column(name = "idempotency_key", length = 120)
    private String idempotencyKey;

    // Financial fields the hotspot callback extracts from Daraja metadata but never
    // persisted before V2026080300. amount + mpesa_receipt are the ledger's canonical values.
    @Column(name = "amount", precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "mpesa_receipt", length = 100)
    private String mpesaReceipt;

    @Column(name = "merchant_request_id", length = 100)
    private String merchantRequestId;

    @Column(name = "customer_id")
    private UUID customerId;

    // Dimension fields for financial reporting (multi-tenant finance)
    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "station_id")
    private Long stationId;

    // Operational station code ('STATION-001'); station_id above is the numeric
    // ledger dimension and is NULL for code-based stations (V2026092503).
    @Column(name = "station_code", length = 50)
    private String stationCode;

    @Column(name = "router_id")
    private Long routerId;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
    @Column(name = "status", length = 50)
    private String status;
    @PrePersist
    public void prePersist() {
        if (datecreated == null) datecreated = LocalDateTime.now(EAT_ZONE);
        if (issuccessfull == null) issuccessfull = false;
        if (id == null) id = UUID.randomUUID();
        if (status == null) status = "INITIATING";
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = LocalDateTime.now(EAT_ZONE);
    }
}
