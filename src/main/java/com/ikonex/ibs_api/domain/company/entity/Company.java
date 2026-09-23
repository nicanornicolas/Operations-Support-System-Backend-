package com.ikonex.ibs_api.domain.company.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "companies")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Company {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "code", nullable = false, unique = true, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "alias", nullable = false, length = 30)
    private String alias;

    @Column(name = "contact_email", length = 100)
    private String contactEmail;

    @Column(name = "contact_phone", length = 30)
    private String contactPhone;

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    // ── Track 2: tenant engine (Company ≡ Tenant) ──
    @Column(name = "subdomain", length = 50)
    private String subdomain;

    @Column(name = "custom_domain", length = 120)
    private String customDomain;

    @Builder.Default
    @Column(name = "custom_domain_verified", nullable = false)
    private Boolean customDomainVerified = false;

    @Column(name = "primary_color", length = 10)
    private String primaryColor;

    @Column(name = "secondary_color", length = 10)
    private String secondaryColor;

    @Column(name = "logo_url", columnDefinition = "TEXT")
    private String logoUrl;

    @Column(name = "support_phone", length = 30)
    private String supportPhone;

    @Column(name = "support_email", length = 100)
    private String supportEmail;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Builder.Default
    @OneToMany(mappedBy = "company", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<PaymentAccount> paymentAccounts = new ArrayList<>();

    @PrePersist
    protected void onCreate() {
        LocalDateTime nowEat = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
        this.createdAt = nowEat;
        this.updatedAt = nowEat;
        if (this.isActive == null) this.isActive = true;
        if (this.customDomainVerified == null) this.customDomainVerified = false;
        if (this.primaryColor == null) this.primaryColor = "#f59e0b";
        if (this.secondaryColor == null) this.secondaryColor = "#18181b";
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
    }
}
