package com.ikonex.ibs_api.bulkalerts.core.entity;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.MailEncryption;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Sending credentials for one channel. tenantId = null is the platform (Ikonex)
 * default, used when a tenant has not configured its own.
 * Secret columns hold ciphertext produced by SecretCipher.
 */
@Getter
@Setter
@Entity
@Table(name = "bulk_alert_setup")
public class BulkAlertSetup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long idxno;

    @Column(name = "tenant_id", length = 50)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AlertChannel channel;

    @Column(nullable = false, length = 30)
    private String provider;

    @Column(nullable = false, length = 100)
    private String name;

    // --- SMS gateway ---
    @Column(name = "sms_username", length = 100)
    private String smsUsername;

    @Column(name = "sms_api_key")
    private String smsApiKey;

    @Column(name = "sms_sender_id", length = 20)
    private String smsSenderId;

    // --- SMTP ---
    @Column(name = "mail_host", length = 150)
    private String mailHost;

    @Column(name = "mail_port")
    private Integer mailPort;

    @Column(name = "mail_username", length = 150)
    private String mailUsername;

    @Column(name = "mail_password")
    private String mailPassword;

    @Column(name = "mail_smtp_auth", nullable = false)
    private boolean mailSmtpAuth = true;

    @Enumerated(EnumType.STRING)
    @Column(name = "mail_encryption", nullable = false, length = 10)
    private MailEncryption mailEncryption = MailEncryption.STARTTLS;

    @Column(name = "from_email", length = 150)
    private String fromEmail;

    @Column(name = "from_name", length = 100)
    private String fromName;

    @Column(name = "reply_to", length = 150)
    private String replyTo;

    // --- control ---
    @Column(name = "is_default", nullable = false)
    private boolean defaultSetup = true;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "daily_limit")
    private Integer dailyLimit;

    @Column(name = "last_test_at")
    private LocalDateTime lastTestAt;

    @Column(name = "last_test_status", length = 20)
    private String lastTestStatus;

    @Column(name = "last_test_message")
    private String lastTestMessage;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public boolean isPlatform() {
        return tenantId == null;
    }
}
