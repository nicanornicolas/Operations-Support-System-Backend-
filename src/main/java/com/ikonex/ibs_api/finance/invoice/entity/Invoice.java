package com.ikonex.ibs_api.finance.invoice.entity;

import com.ikonex.ibs_api.common.util.BusinessTime;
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
import java.util.UUID;

@Entity
@Table(name = "invoices")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Invoice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "invoice_number", nullable = false, unique = true, length = 50)
    private String invoiceNumber;

    @Column(name = "company_id", nullable = false, length = 50)
    private String companyId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_idxno")
    private Long customerIdxno;

    @Column(name = "subscription_id")
    private UUID subscriptionId;

    @Column(name = "package_id")
    private UUID packageId;

    @Column(name = "package_name", nullable = false, length = 100)
    private String packageName;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "tax_amount", precision = 19, scale = 2)
    private BigDecimal taxAmount = BigDecimal.ZERO;

    @Column(nullable = false, length = 30)
    private String status = "UNPAID";

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "payment_reference", length = 100)
    private String paymentReference;

    @Column(name = "created_by_username", length = 100)
    private String createdByUsername;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        if (status == null || status.isBlank()) {
            status = "UNPAID";
        }
        if (taxAmount == null) {
            taxAmount = BigDecimal.ZERO;
        }
        createdAt = BusinessTime.nowEat();
        updatedAt = BusinessTime.nowEat();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = BusinessTime.nowEat();
    }
}