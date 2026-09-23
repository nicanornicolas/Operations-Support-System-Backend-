package com.ikonex.ibs_api.finance.statement.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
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
@Table(name = "statements")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Statement {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID customerId;

    @Column(name = "customer_idxno")
    private Long customerIdxno;

    @Column(nullable = false)
    private LocalDate startDate;

    @Column(nullable = false)
    private LocalDate endDate;

    @Column(columnDefinition = "TEXT")
    private String pdfUrl;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal totalCharges;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal totalPayments;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balanceDue;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "station_id", length = 50)
    private String stationId;

    @Column(name = "company_id", length = 50)
    private String companyId;

    @PrePersist
    protected void onCreate() {
        createdAt = BusinessTime.nowEat();
        if (totalCharges == null) totalCharges = BigDecimal.ZERO;
        if (totalPayments == null) totalPayments = BigDecimal.ZERO;
        if (balanceDue == null) balanceDue = BigDecimal.ZERO;
    }
}
