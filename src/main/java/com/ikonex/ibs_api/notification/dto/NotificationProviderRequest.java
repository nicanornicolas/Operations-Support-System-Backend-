package com.ikonex.ibs_api.notification.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class NotificationProviderRequest {

    @NotBlank(message = "Channel is required")
    private String channel;

    @NotBlank(message = "Provider name is required")
    private String providerName;

    private String apiUrl;
    private String apiKey;
    private String apiSecret;      // raw — will be encrypted before saving
    private String senderId;
    private String fromEmail;
    private String fromName;
    private Boolean isActive = true;
}