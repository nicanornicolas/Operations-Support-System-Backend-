package com.ikonex.ibs_api.notification.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "notification_providers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NotificationProvider {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idxno")
    private Long idxno;

    @Column(name = "channel", nullable = false, length = 20)
    private String channel;

    @Column(name = "provider_name", nullable = false, length = 100)
    private String providerName;

    @Column(name = "api_url", columnDefinition = "TEXT")
    private String apiUrl;

    @Column(name = "api_key", columnDefinition = "TEXT")
    private String apiKey;

    @Column(name = "api_secret", columnDefinition = "TEXT")
    private String apiSecret;

    @Column(name = "sender_id", length = 100)
    private String senderId;

    @Column(name = "from_email", length = 150)
    private String fromEmail;

    @Column(name = "from_name", length = 150, unique = true)
    private String fromName;

    @Column(name = "is_active")
    private Boolean isActive = true;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
    
}