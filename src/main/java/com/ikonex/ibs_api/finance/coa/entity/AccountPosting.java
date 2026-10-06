package com.ikonex.ibs_api.finance.coa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import com.ikonex.ibs_api.common.util.BusinessTime;

@Entity
@Table(
        name = "account_postings",
        uniqueConstraints = @UniqueConstraint(name = "uq_account_postings_source", columnNames = {"source_type", "source_id", "account_code"})
)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AccountPosting {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "account_code", nullable = false, length = 40)
    private String accountCode;

    @Column(name = "source_type", nullable = false, length = 40)
    private String sourceType;

    @Column(name = "source_id", nullable = false)
    private UUID sourceId;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 10)
    private String currency;

    @Column(name = "occurred_at", nullable = false)
    private LocalDateTime occurredAt;

    @Column(columnDefinition = "TEXT")
    private String memo;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @Column(name = "region_id")
    private Long regionId;

    @Column(name = "location_id")
    private Long locationId;

    @Column(name = "station_id")
    private Long stationId;

    @Column(name = "router_id")
    private Long routerId;

    @Column(name = "investor_id")
    private UUID investorId;

    /** The agreement the router was held under when this entry was posted. */
    @Column(name = "investor_agreement_id")
    private UUID investorAgreementId;

    @Builder.Default
    @Column(name = "service_type", length = 20)
    private String serviceType = "GENERIC";

    @Column(name = "package_id")
    private Long packageId;

    @Column(name = "pppoe_package_id")
    private UUID pppoePackageId;

    @Column(name = "customer_id")
    private Long customerId;

    @Column(name = "transaction_id")
    private UUID transactionId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (currency == null || currency.isBlank()) {
            currency = "KES";
        }
        if (serviceType == null) {
            serviceType = "GENERIC";
        }
        if (createdAt == null) {
            createdAt = BusinessTime.nowEat();
        }
    }
}
