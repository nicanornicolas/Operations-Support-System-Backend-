package com.ikonex.ibs_api.domain.company.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@Table(name = "payment_accounts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "company_id", nullable = false)
    private Company company;

    @Column(name = "provider", nullable = false, length = 30)
    private String provider;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 30)
    private PaymentAccountType accountType;

    @Column(name = "short_code", nullable = false, length = 50)
    private String shortCode;

    @Column(name = "account_reference", length = 100)
    private String accountReference;

    @Column(name = "encrypted_consumer_key", length = 512)
    private String encryptedConsumerKey;

    @Column(name = "encrypted_consumer_secret", length = 512)
    private String encryptedConsumerSecret;

    @Column(name = "encrypted_passkey", length = 512)
    private String encryptedPasskey;

    @Builder.Default
    @Column(name = "is_default", nullable = false)
    private Boolean isDefault = false;

    @Builder.Default
    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // ── Daraja Transaction Pull registration ────────────────────────────────
    // null = never attempted (a fresh tenant), which is deliberately distinct from
    // FAILED (attempted and rejected -- an operator has to retry). Registering an
    // already-registered shortcode is an error, so this must be persisted: without it
    // registration would run on every boot and fail forever after the first success.

    @Column(name = "pull_registration_status", length = 20)
    private String pullRegistrationStatus;

    @Column(name = "pull_registered_at")
    private LocalDateTime pullRegisteredAt;

    @Column(name = "pull_registration_error", columnDefinition = "TEXT")
    private String pullRegistrationError;

    @Column(name = "pull_registered_by", length = 64)
    private String pullRegisteredBy;

    /** The organisation's Safaricom line that Pull registration is sent with. Digits only. */
    @Column(name = "pull_nominated_number", length = 20)
    private String pullNominatedNumber;

    /**
     * The short code is deliberately shared with other companies (the database refuses a
     * second company on a short code unless every active account with it says so).
     */
    @Builder.Default
    @Column(name = "shared", nullable = false)
    private Boolean shared = false;

    @PrePersist
    protected void onCreate() {
        LocalDateTime nowEat = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
        this.createdAt = nowEat;
        this.updatedAt = nowEat;
        if (this.isActive == null) this.isActive = true;
        if (this.isDefault == null) this.isDefault = false;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now(ZoneId.of("Africa/Nairobi"));
    }
}
