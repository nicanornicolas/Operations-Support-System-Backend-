package com.ikonex.ibs_api.paymentintegration.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@Table(name = "mpesa_reconciliation_entry")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MpesaReconciliationEntry {
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "reconciliation_date", nullable = false)
    private LocalDate reconciliationDate;

    @Column(name = "receipt_no", nullable = false, length = 100)
    private String receiptNo;

    @Column(name = "checkout_request_id", length = 100)
    private String checkoutRequestId;

    @Column(name = "phone_number", length = 30)
    private String phoneNumber;

    @Column(name = "customer_name", length = 120)
    private String customerName;

    @Column(name = "service_type", length = 20)
    private String serviceType;

    /**
     * Owning company CODE (not the tenant UUID), stamped by the sweep from the company whose
     * Pull shortcode produced the transaction. Without it, entries from every tenant are
     * indistinguishable: ReconciliationDayService counted them by date alone, so one
     * registered shortcode made every company read CONFIRMED.
     *
     * tenant_id already exists on this table (V2026093003) and is maintained by
     * trg_inherit_tenant from trigger_payments; company_id is the code the reporting
     * layer filters on, because that is what the rest of the finance code uses.
     */
    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "transaction_date")
    private LocalDateTime transactionDate;

    @Column(name = "safaricom_exists", nullable = false)
    private Boolean safaricomExists;

    @Column(name = "pppoe_exists", nullable = false)
    private Boolean pppoeExists;

    @Column(name = "hotspot_exists", nullable = false)
    private Boolean hotspotExists;

    @Column(nullable = false, length = 30)
    private String outcome;

    @Column(nullable = false)
    private Boolean resolved;

    @Column(name = "resolution_notes", columnDefinition = "TEXT")
    private String resolutionNotes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        if (safaricomExists == null) safaricomExists = false;
        if (pppoeExists == null) pppoeExists = false;
        if (hotspotExists == null) hotspotExists = false;
        if (resolved == null) resolved = false;
        if (createdAt == null) createdAt = LocalDateTime.now(EAT_ZONE);
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now(EAT_ZONE);
    }
}
