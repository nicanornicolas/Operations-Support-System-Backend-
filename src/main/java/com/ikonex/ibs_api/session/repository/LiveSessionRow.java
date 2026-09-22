package com.ikonex.ibs_api.session.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record LiveSessionRow(
        String subscriberCode,
        String subscriberName,
        String protocol,
        String deviceMac,
        String assignedIp,
        String routerName,
        String routerManagementIp,
        long downloadBytes,
        long uploadBytes,
        LocalDateTime connectedAt,
        LocalDate expiryDate,
        LocalDateTime expiresAt
) {
}
