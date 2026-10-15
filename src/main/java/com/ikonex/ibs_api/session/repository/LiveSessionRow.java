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
        String downloadBytes,
        String uploadBytes,
        LocalDateTime connectedAt,
        LocalDate expiryDate,
        LocalDateTime expiresAt,
        Long sessionId,
        String phone,
        String packageName,
        String voucherCode,
        String mpesaReceipt,
        String amountPaid,
        String nasIp,
        boolean online,
        LocalDateTime lastSeen,
        /** When the router last reported a stop for a purchase it is not reporting now; null otherwise. */
        LocalDateTime offlineSince
) {
}
