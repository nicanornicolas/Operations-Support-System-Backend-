package com.ikonex.ibs_api.domain.reconciliation.listener;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.service.RadiusUserService;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.entitlement.service.EntitlementService;
import com.ikonex.ibs_api.domain.entitlement.service.ExpiryCalculator;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrder;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrderStatus;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.event.PaymentSettledEvent;
import com.ikonex.ibs_api.domain.reconciliation.repository.ServiceOrderRepository;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentSettledEventListener {

    /**
     * Alphabet chosen to avoid visually ambiguous characters (0/O, 1/l/I) so the
     * generated secret is easy to read back to a customer.
     */
    private static final char[] SECRET_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789".toCharArray();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int SECRET_LENGTH = 16;

    private final ServiceOrderRepository serviceOrderRepository;
    private final NetPackageRepository netPackageRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final RadiusUserService radiusUserService;
    private final RadiusCoaService radiusCoaService;
    private final EntitlementService entitlementService;
    private final ExpiryCalculator expiryCalculator;
    private final ServiceEntitlementRepository serviceEntitlementRepository;
    private final TvProvisioningService tvProvisioningService;

    @Async
    @TransactionalEventListener(phase = org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void handlePaymentSettled(PaymentSettledEvent event) {
        log.info("Processing PaymentSettledEvent for order: {}", event.getOrderNumber());

        Optional<ServiceOrder> orderOpt = serviceOrderRepository.findById(event.getServiceOrderId());
        if (orderOpt.isEmpty()) {
            log.error("ServiceOrder not found for id: {}", event.getServiceOrderId());
            return;
        }

        ServiceOrder order = orderOpt.get();

        // Idempotency check: if already COMPLETED, skip
        if (order.getStatus() == ServiceOrderStatus.COMPLETED) {
            log.info("Order {} already COMPLETED, skipping provisioning", event.getOrderNumber());
            return;
        }

        // If not PAID, invalid state
        if (order.getStatus() != ServiceOrderStatus.PAID) {
            log.warn("Order {} status is {}, expected PAID. Skipping provisioning", event.getOrderNumber(), order.getStatus());
            return;
        }

        try {
            if (event.getServiceType() == ServiceType.HOTSPOT) {
                processHotspotProvisioning(event, order);
            } else if (event.getServiceType() == ServiceType.PPPOE) {
                processPppoeProvisioning(event, order);
            } else if (event.getServiceType() == ServiceType.TV) {
                processTvProvisioning(event, order);
            } else {
                log.warn("Unknown service type: {} for order {}", event.getServiceType(), event.getOrderNumber());
            }

            // Update order status to COMPLETED
            order.setStatus(ServiceOrderStatus.COMPLETED);
            serviceOrderRepository.save(order);
            log.info("Order {} status updated to COMPLETED", event.getOrderNumber());

        } catch (Exception e) {
            log.error("Failed to provision RADIUS credentials for order {}: {}", event.getOrderNumber(), e.getMessage(), e);
            order.setStatus(ServiceOrderStatus.FAILED);
            serviceOrderRepository.save(order);
            log.info("Order {} status updated to FAILED", event.getOrderNumber());
        }
    }

    private void processTvProvisioning(PaymentSettledEvent event, ServiceOrder order) {
        if (event.getPackageId() == null) {
            throw new RuntimeException("TV order missing package id: " + event.getOrderNumber());
        }
        // Shared TvProvisioningService: guest-safe MAB triple-write + TV entitlement.
        // MAC comes from the settlement (event.macAddress = payment_intents.mac_address).
        com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement entitlement =
                tvProvisioningService.provisionTvForOrder(
                        event.getCustomerId(),
                        event.getCompanyId(),
                        event.getStationId(),
                        event.getRouterId(),
                        event.getPackageId(),
                        event.getMacAddress(),
                        event.getIpAddress(),
                        null,
                        event.getServiceOrderId());
        log.info("TV provisioning completed for order {}: entitlement {}",
                event.getOrderNumber(), entitlement.getEntitlementCode());
    }

    private void processHotspotProvisioning(PaymentSettledEvent event, ServiceOrder order) {
        String username = "hs_" + event.getCustomerId();
        String password = resolveOrGenerateSecret(order);

        Optional<NetPackage> netPackageOpt = netPackageRepository.findById(event.getPackageId());
        if (netPackageOpt.isEmpty()) {
            log.error("NetPackage not found for id: {}", event.getPackageId());
            throw new RuntimeException("NetPackage not found: " + event.getPackageId());
        }

        NetPackage netPackage = netPackageOpt.get();
        String rateLimit = netPackage.getRateLimit();

        // Use shared ExpiryCalculator
        LocalDateTime expiryDate = expiryCalculator.calculateHotspotExpiry(event.getPackageId());

        // Create entitlement BEFORE RADIUS provisioning
        ServiceEntitlement entitlement = entitlementService.createEntitlementFromPayment(
            event,
            event.getMacAddress(),
            event.getIpAddress(),
            "PHONE"
        );

        log.info("Provisioning Hotspot RADIUS credentials for username: {}, rateLimit: {}, expiry: {}",
                username, rateLimit, expiryDate);

        radiusUserService.createUser(username, password, rateLimit, expiryDate);
        log.info("Hotspot RADIUS credentials created successfully for username: {}", username);

        // Mark entitlement ACTIVE after successful RADIUS provisioning
        entitlement.setStatus(EntitlementStatus.ACTIVE);
        serviceEntitlementRepository.save(entitlement);
    }

    private void processPppoeProvisioning(PaymentSettledEvent event, ServiceOrder order) {
        String username = "pppoe_" + event.getCustomerId();
        String password = resolveOrGenerateSecret(order);

        Optional<PppoePackage> pppoePackageOpt = pppoePackageRepository.findById(event.getPppoePackageId());
        if (pppoePackageOpt.isEmpty()) {
            log.error("PppoePackage not found for id: {}", event.getPppoePackageId());
            throw new RuntimeException("PppoePackage not found: " + event.getPppoePackageId());
        }

        PppoePackage pppoePackage = pppoePackageOpt.get();
        String rateLimit = pppoePackage.getMikrotikRateLimit();

        // Use shared ExpiryCalculator
        LocalDateTime expiryDate = expiryCalculator.calculatePppoeExpiry(event.getPppoePackageId());

        // Create entitlement BEFORE RADIUS provisioning
        ServiceEntitlement entitlement = entitlementService.createEntitlementFromPayment(
            event,
            event.getMacAddress(),
            event.getIpAddress(),
            "ROUTER"
        );

        log.info("Provisioning PPPoE RADIUS credentials for username: {}, rateLimit: {}, expiry: {}",
                username, rateLimit, expiryDate);

        radiusUserService.createUser(username, password, rateLimit, expiryDate);
        log.info("PPPoE RADIUS credentials created successfully for username: {}", username);

        // Mark entitlement ACTIVE after successful RADIUS provisioning
        entitlement.setStatus(EntitlementStatus.ACTIVE);
        serviceEntitlementRepository.save(entitlement);

        // Issue CoA disconnect to force session reconnection with new credentials
        try {
            log.info("Issuing CoA disconnect for PPPoE username: {}", username);
            radiusCoaService.disconnectSession(username, "127.0.0.1", null);
            log.info("CoA disconnect sent successfully for username: {}", username);
        } catch (Exception e) {
            log.warn("CoA disconnect failed for username: {}. This is non-critical, customer will reconnect automatically. Error: {}",
                    username, e.getMessage());
        }
    }

    /**
     * Returns the RADIUS password for a settled payment, generating and persisting
     * a server-side {@link SecureRandom} secret on the order if one does not yet
     * exist. The order's {@code provisioningSecret} is reused on retry to keep
     * the credential stable across idempotent re-runs.
     * <p>
     * Previously the password was derived from {@code mpesaReceiptNumber} or
     * {@code orderNumber} — both of which are externally observable (SMS, payment
     * receipts, customer dashboards) and therefore not a real secret.
     */
    private String resolveOrGenerateSecret(ServiceOrder order) {
        if (order.getProvisioningSecret() != null && !order.getProvisioningSecret().isBlank()) {
            return order.getProvisioningSecret();
        }
        String secret = generateSecureSecret(SECRET_LENGTH);
        order.setProvisioningSecret(secret);
        serviceOrderRepository.save(order);
        return secret;
    }

    private String generateSecureSecret(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(SECRET_ALPHABET[SECURE_RANDOM.nextInt(SECRET_ALPHABET.length)]);
        }
        return sb.toString();
    }
}
