package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * Grants the TV entitlement for a settled trigger_payments row, from the MAC stored
 * on the payment (the captive-portal TV flow has no hotspot session).
 * <p>
 * Shared by the post-commit settlement listener and the retry sweep. Guarantees:
 * <ul>
 *   <li><b>At most once per payment.</b> Transaction B locks the payment row
 *       (SELECT ... FOR UPDATE), returns if {@code provisioned_at} is set, and writes
 *       the entitlement, the service_orders anchor and {@code provisioned_at} in the
 *       same transaction, so a concurrent listener and sweep cannot both extend.</li>
 *   <li><b>Failures park, never roll back money.</b> On any exception B rolls back as a
 *       unit and transaction C records the attempt, the operator-facing error and
 *       status {@code PAID_PROVISIONING_FAILED}. The payment stays settled.</li>
 *   <li>{@code provisioning_attempts} is cumulative across listener and sweeps.</li>
 * </ul>
 */
@Slf4j
@Service
public class TvPaymentProvisioningService {

    public enum Outcome { PROVISIONED, ALREADY_PROVISIONED, NOT_ELIGIBLE, MAC_MISSING, FAILED }

    public static final String STATUS_PROVISIONING_FAILED = "PAID_PROVISIONING_FAILED";
    public static final String STATUS_MAC_MISSING = "PAID_TV_MAC_MISSING";
    public static final String STATUS_GL_PENDING = "PAID_GL_PENDING";
    public static final String STATUS_COMPLETED = "COMPLETED";

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final TvProvisioningService tvProvisioningService;
    private final TransactionTemplate requiresNew;
    private final HotspotSessionService hotspotSessionService;

    @Value("${tv.provisioning.max-attempts:10}")
    private int maxAttempts = 10;

    public TvPaymentProvisioningService(TriggerPaymentRepository triggerPaymentRepository,
                                        TvProvisioningService tvProvisioningService,
                                        PlatformTransactionManager transactionManager,
                                        HotspotSessionService hotspotSessionService) {
        this.hotspotSessionService = hotspotSessionService;
        this.triggerPaymentRepository = triggerPaymentRepository;
        this.tvProvisioningService = tvProvisioningService;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public Outcome provision(UUID paymentId) {
        try {
            Outcome outcome = requiresNew.execute(status -> provisionLocked(paymentId));
            if (outcome == Outcome.PROVISIONED) {
                log.info("[TV-PROVISION] Payment {} provisioned", paymentId);
                // The RADIUS rows are committed: have the router log the TV in without a Wi-Fi reconnect.
                triggerPaymentRepository.findById(paymentId).ifPresent(payment ->
                        hotspotSessionService.retryMacLogin(payment.getRouterId(), payment.getMacAddress()));
            }
            return outcome;
        } catch (Exception e) {
            log.error("[TV-PROVISION] Provisioning failed for payment {}: {}", paymentId, e.getMessage(), e);
            try {
                requiresNew.executeWithoutResult(status -> recordFailure(paymentId, e));
            } catch (Exception markEx) {
                log.error("[TV-PROVISION] Could not record provisioning failure for payment {}", paymentId, markEx);
            }
            return Outcome.FAILED;
        }
    }

    private Outcome provisionLocked(UUID paymentId) {
        TriggerPayment payment = triggerPaymentRepository.findByIdForUpdate(paymentId).orElse(null);
        if (payment == null || !Boolean.TRUE.equals(payment.getIssuccessfull())) {
            return Outcome.NOT_ELIGIBLE;
        }
        if (payment.getProvisionedAt() != null) {
            return Outcome.ALREADY_PROVISIONED;
        }
        if (payment.getMacAddress() == null || payment.getMacAddress().isBlank()) {
            // Nothing to provision against: park for an operator to capture the MAC.
            if (!STATUS_GL_PENDING.equals(payment.getStatus())) {
                payment.setStatus(STATUS_MAC_MISSING);
            }
            payment.setProvisioningLastError("DEVICE_MAC_MISSING");
            triggerPaymentRepository.save(payment);
            return Outcome.MAC_MISSING;
        }
        if (payment.getPackageId() == null) {
            throw new IllegalStateException("TV payment has no package_id");
        }

        String ownerPhone = payment.getVerifyPhone() != null && !payment.getVerifyPhone().isBlank()
                ? payment.getVerifyPhone() : payment.getCustomerNumber();
        ServiceEntitlement entitlement = tvProvisioningService.provisionTvForPayment(
                payment.getCustomerIdxno(),
                ownerPhone,
                payment.getMacAddress(),
                payment.getPackageId().longValue(),
                payment.getCompanyId(),
                payment.getStationId(),
                payment.getRouterId(),
                orderNumber(payment),
                payment.getAmount());

        payment.setProvisioningAttempts(attempts(payment) + 1);
        payment.setProvisioningLastAttemptAt(BusinessTime.nowEat());
        payment.setProvisionedAt(BusinessTime.nowEat());
        payment.setProvisioningLastError(null);
        payment.setTvEntitlementId(entitlement != null ? entitlement.getId() : null);
        // A pending GL post stays visible to the force-post flow; provisioned_at is the
        // authoritative provisioning marker either way.
        if (!STATUS_GL_PENDING.equals(payment.getStatus())) {
            payment.setStatus(STATUS_COMPLETED);
        }
        triggerPaymentRepository.save(payment);
        return Outcome.PROVISIONED;
    }

    private void recordFailure(UUID paymentId, Exception cause) {
        triggerPaymentRepository.findByIdForUpdate(paymentId).ifPresent(payment -> {
            if (payment.getProvisionedAt() != null) {
                return;
            }
            payment.setProvisioningAttempts(attempts(payment) + 1);
            payment.setProvisioningLastAttemptAt(BusinessTime.nowEat());
            payment.setProvisioningLastError(truncate(cause.getClass().getSimpleName() + ": " + cause.getMessage()));
            if (!STATUS_GL_PENDING.equals(payment.getStatus())) {
                payment.setStatus(STATUS_PROVISIONING_FAILED);
            }
            triggerPaymentRepository.save(payment);
        });
    }

    static String orderNumber(TriggerPayment payment) {
        return "TVP-" + payment.getId();
    }

    private static int attempts(TriggerPayment payment) {
        return payment.getProvisioningAttempts() == null ? 0 : payment.getProvisioningAttempts();
    }

    private static String truncate(String s) {
        return s == null ? null : (s.length() > 500 ? s.substring(0, 500) : s);
    }
}
