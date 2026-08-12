package com.ikonex.ibs_api.domain.reconciliation.listener;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.service.RadiusUserService;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrder;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrderStatus;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.event.PaymentSettledEvent;
import com.ikonex.ibs_api.domain.reconciliation.repository.ServiceOrderRepository;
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

import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentSettledEventListener {

    private final ServiceOrderRepository serviceOrderRepository;
    private final NetPackageRepository netPackageRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final RadiusUserService radiusUserService;
    private final RadiusCoaService radiusCoaService;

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
                processHotspotProvisioning(event);
            } else if (event.getServiceType() == ServiceType.PPPOE) {
                processPppoeProvisioning(event);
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

    private void processHotspotProvisioning(PaymentSettledEvent event) {
        String username = "hs_" + event.getCustomerId();
        String password = event.getMpesaReceiptNumber() != null ? event.getMpesaReceiptNumber() : "default";

        Optional<NetPackage> netPackageOpt = netPackageRepository.findById(event.getPackageId());
        if (netPackageOpt.isEmpty()) {
            log.error("NetPackage not found for id: {}", event.getPackageId());
            throw new RuntimeException("NetPackage not found: " + event.getPackageId());
        }

        NetPackage netPackage = netPackageOpt.get();
        String rateLimit = netPackage.getRateLimit();

        // Calculate expiry date based on validityType and validityValue
        LocalDateTime expiryDate = calculateHotspotExpiry(netPackage);

        log.info("Provisioning Hotspot RADIUS credentials for username: {}, rateLimit: {}, expiry: {}",
                username, rateLimit, expiryDate);

        radiusUserService.createUser(username, password, rateLimit, expiryDate);
        log.info("Hotspot RADIUS credentials created successfully for username: {}", username);
    }

    private void processPppoeProvisioning(PaymentSettledEvent event) {
        String username = "pppoe_" + event.getCustomerId();
        String password = event.getMpesaReceiptNumber() != null ? event.getMpesaReceiptNumber() : "default";

        Optional<PppoePackage> pppoePackageOpt = pppoePackageRepository.findById(event.getPppoePackageId());
        if (pppoePackageOpt.isEmpty()) {
            log.error("PppoePackage not found for id: {}", event.getPppoePackageId());
            throw new RuntimeException("PppoePackage not found: " + event.getPppoePackageId());
        }

        PppoePackage pppoePackage = pppoePackageOpt.get();
        String rateLimit = pppoePackage.getMikrotikRateLimit();

        // Calculate expiry date based on durationDays
        LocalDateTime expiryDate = BusinessTime.nowEat().plusDays(pppoePackage.getDurationDays());

        log.info("Provisioning PPPoE RADIUS credentials for username: {}, rateLimit: {}, expiry: {}",
                username, rateLimit, expiryDate);

        radiusUserService.createUser(username, password, rateLimit, expiryDate);
        log.info("PPPoE RADIUS credentials created successfully for username: {}", username);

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

    private LocalDateTime calculateHotspotExpiry(NetPackage netPackage) {
        LocalDateTime now = BusinessTime.nowEat();
        String validityType = netPackage.getValidityType();
        Integer validityValue = netPackage.getValidityValue();

        if (validityValue == null) {
            log.warn("NetPackage validityValue is null, defaulting to 1 day");
            return now.plusDays(1);
        }

        if ("HOURS".equalsIgnoreCase(validityType)) {
            return now.plusHours(validityValue);
        } else if ("DAYS".equalsIgnoreCase(validityType)) {
            return now.plusDays(validityValue);
        } else {
            log.warn("Unknown validityType: {}, defaulting to days", validityType);
            return now.plusDays(validityValue);
        }
    }
}
