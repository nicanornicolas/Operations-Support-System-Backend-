package com.ikonex.ibs_api.domain.entitlement.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.event.PaymentSettledEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class EntitlementService {

    private final ServiceEntitlementRepository entitlementRepository;
    private final ExpiryCalculator expiryCalculator;

    @Transactional
    public ServiceEntitlement createEntitlementFromPayment(PaymentSettledEvent event, String macAddress, String ipAddress, String deviceClass) {
        LocalDateTime now = BusinessTime.nowEat();
        LocalDateTime expiresAt = calculateExpiry(event);

        String datePrefix = now.format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String entitlementCode = "ENT-" + event.getServiceType().name() + "-" + datePrefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        ServiceEntitlement entitlement = ServiceEntitlement.builder()
                .entitlementCode(entitlementCode)
                .customerId(event.getCustomerId())
                .serviceOrderId(event.getServiceOrderId())
                .packageId(event.getPackageId())
                .pppoePackageId(event.getPppoePackageId())
                .serviceType(event.getServiceType())
                .deviceClass(deviceClass != null ? deviceClass : "PHONE")
                .routerId(event.getRouterId() != null ? event.getRouterId() : 1L)
                .stationId(event.getStationId())
                .macAddress(macAddress)
                .ipAddress(ipAddress)
                .startsAt(now)
                .expiresAt(expiresAt)
                .status(EntitlementStatus.AUTHORIZED)
                .companyId(event.getCompanyId())
                .build();

        entitlement = entitlementRepository.save(entitlement);
        log.info("Created ServiceEntitlement {} for Customer {}, Expiry: {}", entitlementCode, entitlement.getCustomerId(), expiresAt);
        return entitlement;
    }

    private LocalDateTime calculateExpiry(PaymentSettledEvent event) {
        if (event.getPackageId() != null) {
            return expiryCalculator.calculateHotspotExpiry(event.getPackageId());
        }
        if (event.getPppoePackageId() != null) {
            return expiryCalculator.calculatePppoeExpiry(event.getPppoePackageId());
        }
        return BusinessTime.nowEat().plusHours(24);
    }
}
