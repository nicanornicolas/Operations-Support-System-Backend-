package com.ikonex.ibs_api.domain.entitlement.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.event.PaymentSettledEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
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

    Optional<ServiceEntitlement> findExtendableTvEntitlement(String macAddress, UUID companyId, Long customerIdxno,
                                                            EntitlementStatus status) {
        if (companyId == null) {
            return Optional.empty();
        }
        return entitlementRepository
                .findByMacAddressAndServiceTypeAndStatusAndCompanyIdOrderByCreatedAtAsc(macAddress, ServiceType.TV, status, companyId)
                .stream()
                .filter(e -> e.getCustomerId() == null || customerIdxno == null || e.getCustomerId().equals(customerIdxno))
                .findFirst();
    }

    /**
     * Creates a new TV entitlement (device_class='TV') or rolls an existing
     * ACTIVE/AUTHORIZED one forward from its current expiry. Used by both the
     * live captive-portal TV path and the service_orders reconciliation path.
     */
    @Transactional
    public ServiceEntitlement createOrExtendTvEntitlement(Long customerIdxno, UUID companyId, Long stationId,
                                                           Long routerId, Long packageId, String macAddress,
                                                           String ipAddress, UUID serviceOrderId) {
        LocalDateTime now = BusinessTime.nowEat();
        // Only an entitlement of the SAME company and the same (or an unassigned)
        // customer may be extended: a MAC-only lookup let a purchase in one tenant
        // extend another tenant's or another customer's entitlement.
        Optional<ServiceEntitlement> existing = findExtendableTvEntitlement(macAddress, companyId, customerIdxno, EntitlementStatus.ACTIVE)
                .or(() -> findExtendableTvEntitlement(macAddress, companyId, customerIdxno, EntitlementStatus.AUTHORIZED));

        if (existing.isPresent()) {
            ServiceEntitlement entitlement = existing.get();
            // Idempotency guard: a replayed/duplicated settlement of the SAME
            // order must not extend the period twice (auto-heal/force-post replays,
            // concurrent STK-query races). The portal path passes a throwaway UUID
            // (no service_order exists) so real successive purchases still stack.
            if (entitlement.getServiceOrderId() != null && serviceOrderId != null
                    && entitlement.getServiceOrderId().equals(serviceOrderId)) {
                log.info("[TV-ENT] Order {} already granted entitlement {}; no-op on replay",
                        serviceOrderId, entitlement.getEntitlementCode());
                return entitlement;
            }
            LocalDateTime base = entitlement.getExpiresAt() != null && entitlement.getExpiresAt().isAfter(now)
                    ? entitlement.getExpiresAt() : now;
            entitlement.setExpiresAt(expiryCalculator.calculateHotspotExpiryFrom(packageId, base));
            entitlement.setStatus(EntitlementStatus.ACTIVE);
            if (entitlement.getCustomerId() == null) entitlement.setCustomerId(customerIdxno);
            entitlement = entitlementRepository.save(entitlement);
            log.info("Extended TV entitlement {} for MAC {} → {}", entitlement.getEntitlementCode(), macAddress, entitlement.getExpiresAt());
            return entitlement;
        }

        String entitlementCode = "ENT-TV-" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
                + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        ServiceEntitlement entitlement = ServiceEntitlement.builder()
                .entitlementCode(entitlementCode)
                .customerId(customerIdxno)
                .serviceOrderId(serviceOrderId)
                .packageId(packageId)
                .serviceType(ServiceType.TV)
                .deviceClass("TV")
                .routerId(routerId != null ? routerId : 1L)
                .stationId(stationId)
                .macAddress(macAddress)
                .ipAddress(ipAddress)
                .startsAt(now)
                .expiresAt(expiryCalculator.calculateHotspotExpiryFrom(packageId, now))
                .status(EntitlementStatus.ACTIVE)
                .companyId(companyId)
                .build();
        entitlement = entitlementRepository.save(entitlement);
        log.info("Created TV entitlement {} for customer {}, MAC {}, expiry {}",
                entitlementCode, customerIdxno, macAddress, entitlement.getExpiresAt());
        return entitlement;
    }
}
