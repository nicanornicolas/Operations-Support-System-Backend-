package com.ikonex.ibs_api.notification.dto;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class NotificationProviderResponse {
    private Long idxno;
    private String channel;
    private String providerName;
    private String apiUrl;
    private String apiKey;
    private String senderId;
    private String fromEmail;
    private String fromName;
    private Boolean isActive;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    // NOTE: apiSecret is intentionally excluded from response
}