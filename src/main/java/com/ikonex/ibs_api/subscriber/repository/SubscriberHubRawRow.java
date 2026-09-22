package com.ikonex.ibs_api.subscriber.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record SubscriberHubRawRow(
        Long id,
        String code,
        String fullName,
        String phone,
        String email,
        LocalDateTime createdAt,
        Boolean userActive,
        String accountStatus,
        String subscriptionStatus,
        LocalDate expiryDate,
        String pppoePackageName,
        Long downloadSpeed,
        BigDecimal pppoePrice,
        String nasName,
        String ipAddress,
        String deviceType,
        String macAddress,
        String customerDeviceServiceType,
        String tvPackageCategory,
        String hotspotSessionStatus,
        BigDecimal unpaidBalance,
        LocalDateTime lastOnlineAt
) {
}
