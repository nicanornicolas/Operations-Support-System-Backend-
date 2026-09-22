package com.ikonex.ibs_api.subscriber.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Builder
@Schema(description = "Unified subscriber hub row.")
public class SubscriberHubRow {
    private Long id;
    private String code;
    private String fullName;
    private String phone;
    private String email;
    private String type;
    private String planName;
    private String planSpeed;
    private BigDecimal planPrice;
    private String expiryText;
    private LocalDate expiryDate;
    private Boolean isExpiringToday;
    private String status;
    private String nasName;
    private String deviceType;
    private String macAddress;
    private String ipAddress;
}
