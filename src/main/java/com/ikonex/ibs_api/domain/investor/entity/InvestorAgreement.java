package com.ikonex.ibs_api.domain.investor.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "investor_agreements")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class InvestorAgreement {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "agreement_code", unique = true, nullable = false, length = 50)
    private String agreementCode;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "investor_id", nullable = false)
    private UUID investorId;

    /** INVESTOR, or COMPANY for a company's own standing agreement (what no investor holds). */
    @Column(name = "kind", nullable = false, length = 20)
    @Builder.Default
    private String kind = "INVESTOR";

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "effective_start_date", nullable = false)
    private LocalDate effectiveStartDate;

    @Column(name = "effective_end_date")
    private LocalDate effectiveEndDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private AgreementStatus status = AgreementStatus.ACTIVE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
