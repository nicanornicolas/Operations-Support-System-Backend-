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
import java.time.ZoneId;
import java.util.UUID;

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
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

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

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (currency == null || currency.isBlank()) {
            currency = "KES";
        }
        if (createdAt == null) {
            createdAt = LocalDateTime.now(EAT_ZONE);
        }
    }
}
