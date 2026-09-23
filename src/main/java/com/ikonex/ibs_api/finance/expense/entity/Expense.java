package com.ikonex.ibs_api.finance.expense.entity;

import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategoryConverter;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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

import com.ikonex.ibs_api.common.util.BusinessTime;

@Entity
@Table(name = "expenses")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Expense {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private String description;

    @Convert(converter = ExpenseCategoryConverter.class)
    @Column(nullable = false, length = 30)
    private ExpenseCategory category;

    @Column(name = "expense_type", nullable = false, length = 100)
    private String expenseType;

    @Column(nullable = false, length = 10)
    @Builder.Default
    private String currency = "KES";

    @Column(nullable = false, precision = 19, scale = 2)
    @Builder.Default
    private BigDecimal tax = BigDecimal.ZERO;

    @Column(nullable = false, length = 30)
    @Builder.Default
    private String status = "PENDING";

    @Column(name = "payment_method", nullable = false, length = 50)
    @Builder.Default
    private String paymentMethod = "CASH";

    @Column(nullable = false)
    private LocalDate expenseDate;

    @Column(columnDefinition = "TEXT")
    private String receiptUrl;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_id")
    private CustomerUser createdBy;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "expense_number", length = 50)
    private String expenseNumber;

    @Column(name = "vendor_name", length = 100)
    private String vendorName;

    @Column(name = "reference_number", length = 100)
    private String referenceNumber;

    @Column(name = "recorded_by_username", length = 100)
    private String recordedByUsername;

    @PrePersist
    protected void onCreate() {
        if (expenseType == null || expenseType.isBlank()) {
            expenseType = category != null ? category.name() : ExpenseCategory.OTHER.name();
        }
        if (currency == null || currency.isBlank()) {
            currency = "KES";
        }
        if (tax == null) {
            tax = BigDecimal.ZERO;
        }
        if (status == null || status.isBlank()) {
            status = "PENDING";
        }
        if (paymentMethod == null || paymentMethod.isBlank()) {
            paymentMethod = "CASH";
        }
        createdAt = BusinessTime.nowEat();
        updatedAt = BusinessTime.nowEat();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = BusinessTime.nowEat();
    }
}
