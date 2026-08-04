package com.ikonex.ibs_api.paymentintegration.entity;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@Table(name = "triger_payments")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TriggerPayment {

    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(columnDefinition = "SERIAL")
    private Integer idxno;

    // UUID surrogate (V2026080300). PK stays idxno for backward compatibility; this
    // stable UUID is the ledger's account_postings.source_id for hotspot receipts.
    @Column(name = "id", updatable = false, unique = true)
    private UUID id;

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

    @Column(name = "checkout_request_id", length = 100)
    private String checkoutRequestId;

    // Financial fields the hotspot callback extracts from Daraja metadata but never
    // persisted before V2026080300. amount + mpesa_receipt are the ledger's canonical values.
    @Column(name = "amount", precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "mpesa_receipt", length = 100)
    private String mpesaReceipt;

    @Column(name = "merchant_request_id", length = 100)
    private String merchantRequestId;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    public void prePersist() {
        if (datecreated == null) datecreated = LocalDateTime.now(EAT_ZONE);
        if (issuccessfull == null) issuccessfull = false;
        if (id == null) id = UUID.randomUUID();
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = LocalDateTime.now(EAT_ZONE);
    }
}












































/*
package com.ikonex.ibs_api.paymentintegration.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "triger_payments")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TriggerPayment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(columnDefinition = "SERIAL")
    private Integer idxno;

    @Column(name = "package_id")
    private Integer packageId;

    @Column(name = "datecreated")
    private LocalDateTime datecreated;

    @Column(name = "paymentmode", length = 50)
    private String paymentmode;

    @Column(name = "customer_number", length = 100)
    private String customerNumber;

    @Column(name = "issuccessfull")
    private Boolean issuccessfull;

    @PrePersist
    public void prePersist() {
        if (datecreated == null) datecreated = LocalDateTime.now();
        if (issuccessfull == null) issuccessfull = false;
    }
}
*/