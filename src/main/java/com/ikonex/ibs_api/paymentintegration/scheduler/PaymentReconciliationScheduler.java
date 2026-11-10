package com.ikonex.ibs_api.paymentintegration.scheduler;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.HotspotProvisioningEventListener;
import com.ikonex.ibs_api.paymentintegration.service.StkStatusCheck;
import com.ikonex.ibs_api.tv.service.TvPaymentProvisioningService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/** Recovery path for accepted STK requests whose callback was never delivered. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentReconciliationScheduler {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final StkStatusCheck stkStatusCheck;
    private final HotspotProvisioningEventListener hotspotProvisioningEventListener;
    private final TvPaymentProvisioningService tvPaymentProvisioningService;
    private final TenantRunner tenantRunner;

    @Value("${tv.provisioning.retry-window-minutes:1440}")
    private int tvProvisioningRetryWindowMinutes;

    @Value("${mpesa.reconciliation.time-window-minutes:30}")
    private int reconciliationTimeWindowMinutes;

    @Value("${hotspot.provisioning.retry-window-minutes:60}")
    private int provisioningRetryWindowMinutes;

    @Scheduled(fixedDelayString = "${mpesa.reconciliation.fixed-delay-ms:120000}")
    public void reconcileStuckPayments() {
        // datecreated is Africa/Nairobi wall clock: the window must be too, or a UTC
        // JVM shifts it by three hours and never sees fresh payments.
        LocalDateTime endTime = BusinessTime.nowEat().minusMinutes(2);
        LocalDateTime startTime = endTime.minusMinutes(reconciliationTimeWindowMinutes);

        List<TriggerPayment> payments = triggerPaymentRepository.findPendingPaymentsInTimeWindow(
                List.of("INITIATING", "PENDING", "PENDING_USER_PIN"), startTime, endTime);

        tenantRunner.forEachByCompany("job:stk-recovery", payments, TriggerPayment::getCompanyId, payment -> {
            if (payment.getCheckoutRequestId() == null || payment.getCheckoutRequestId().isBlank()) {
                return; // no accepted request exists to query
            }
            try {
                // the payment's own tenant: StkStatusCheck queries with the payment's company
                stkStatusCheck.check(payment);
            } catch (Exception e) {
                log.error("STK reconciliation failed for {}", payment.getCheckoutRequestId(), e);
            }
        });
    }

    /**
     * Paid-but-not-connected recovery: a settled hotspot payment whose provisioning
     * failed (or never ran) is retried until it reaches COMPLETED or its initiation
     * time ages out of the window (bounding retries of a permanent failure). The
     * 5-minute floor keeps the sweep off payments the settlement event is still
     * provisioning.
     */
    @Scheduled(fixedDelayString = "${hotspot.provisioning.retry-delay-ms:120000}")
    public void retryUnprovisionedPayments() {
        LocalDateTime endTime = BusinessTime.nowEat().minusMinutes(5);
        LocalDateTime startTime = endTime.minusMinutes(provisioningRetryWindowMinutes);

        List<TriggerPayment> payments = triggerPaymentRepository.findPendingPaymentsInTimeWindow(
                List.of("PAID_GL_POSTED", "PAID_GL_PENDING", "PAID_PROVISIONING_FAILED"), startTime, endTime);

        tenantRunner.forEachByCompany("job:hotspot-provision-retry", payments, TriggerPayment::getCompanyId, payment -> {
            if (payment.getSessionId() == null) {
                return; // legacy /trigger-payment rows have no session to activate
            }
            if (hotspotProvisioningEventListener.provision(payment.getId())) {
                log.warn("Recovered unprovisioned hotspot payment {} (was {})", payment.getId(), payment.getStatus());
            }
        });
    }

    /**
     * Paid-but-no-TV-entitlement recovery. Covers captive-portal TV purchases, which
     * have a MAC but no hotspot session (the hotspot sweep above skips them). A row is
     * retried while it settled inside {@code tv.provisioning.retry-window-minutes}
     * (default 24h) and has fewer than {@code tv.provisioning.max-attempts} attempts;
     * after that it stays parked for an operator. Each attempt is idempotent per
     * payment (row lock + provisioned_at), so overlapping with the settlement
     * listener cannot extend an entitlement twice.
     */
    @Scheduled(fixedDelayString = "${tv.provisioning.retry-delay-ms:120000}")
    public void retryUnprovisionedTvPayments() {
        LocalDateTime endTime = BusinessTime.nowEat().minusMinutes(2);
        LocalDateTime startTime = endTime.minusMinutes(tvProvisioningRetryWindowMinutes);
        List<TriggerPayment> payments;
        try {
            payments = triggerPaymentRepository.findTvPaymentsAwaitingProvisioning(
                    startTime, endTime, tvPaymentProvisioningService.maxAttempts());
        } catch (Exception e) {
            log.error("[TV-PROVISION] Could not load unprovisioned TV payments", e);
            return;
        }
        tenantRunner.forEachByCompany("job:tv-provision-retry", payments, TriggerPayment::getCompanyId, payment -> {
            TvPaymentProvisioningService.Outcome outcome = tvPaymentProvisioningService.provision(payment.getId());
            if (outcome == TvPaymentProvisioningService.Outcome.PROVISIONED) {
                log.warn("[TV-PROVISION] Recovered unprovisioned TV payment {} (was {})", payment.getId(), payment.getStatus());
            }
        });
    }

}
