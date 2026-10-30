package com.ikonex.ibs_api.domain.investor.entity;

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
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The investor register. A platform record: an investor may work with several companies,
 * so it has no company of its own. Companies reach it through {@code company_investors}.
 */
@Entity
@Table(name = "investors")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Investor {

    public static final String ACTIVE = "ACTIVE";
    public static final String RETIRED = "RETIRED";
    public static final String KIND_INVESTOR = "INVESTOR";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** INV-000001, issued by the database. */
    @Generated(event = EventType.INSERT)
    @Column(name = "code", insertable = false, updatable = false, length = 20)
    private String code;

    @Column(name = "legal_name", nullable = false, length = 160)
    private String legalName;

    @Column(name = "contact_name", length = 120)
    private String contactName;

    @Column(name = "phone", length = 30)
    private String phone;

    @Column(name = "email", length = 160)
    private String email;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private String status = ACTIVE;

    /** INVESTOR, or COMPANY for the record that stands for a company as payer of its own system fee. */
    @Column(name = "kind", nullable = false, length = 20, updatable = false)
    @Builder.Default
    private String kind = "INVESTOR";

    @Column(name = "created_by", length = 100, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
