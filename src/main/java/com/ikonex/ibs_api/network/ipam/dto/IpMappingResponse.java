package com.ikonex.ibs_api.network.ipam.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IpMappingResponse {
    private String ipAddress;
    private String macAddress;
    private String username;
    private String serviceType;
    private String stationName;
    private String routerName;
    private String status;
    private LocalDateTime lastSeen;

    private String subscriberPhone;
    private String mpesaReceipt;
    private String voucher;
    private LocalDateTime expiresAt;
    private String nasIp;
    private Long bytesIn;
    private Long bytesOut;
}
