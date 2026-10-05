package com.ikonex.ibs_api.paymentintegration.scheduler;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.HotspotProvisioningEventListener;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.paymentintegration.service.UnifiedPaymentCallbackService;
import com.ikonex.ibs_api.tv.service.TvPaymentProvisioningService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Recovery path for accepted STK requests whose callback was never delivered. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentReconciliationScheduler {

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final MpesaService mpesaService;
    private final UnifiedPaymentCallbackService callbackService;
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
                // The payment's own tenant: queryStkPush(id) alone passes a null company,
                // which MpesaService rejects, so recovery never ran.
                StkPushQueryResponseDto result = mpesaService.queryStkPush(
                        payment.getCheckoutRequestId(), payment.getCompanyId());
                Integer resultCode = result.getResultCode();
                if (resultCode == null) {
                    log.debug("STK query for {} is not final yet: {}", payment.getCheckoutRequestId(), result.getResponseDescription());
                } else if (resultCode == 0) {
                    callbackService.processCallback(synthesizeCallback(payment.getCheckoutRequestId(), result));
                    log.warn("Recovered successful payment {} through STK reconciliation", payment.getCheckoutRequestId());
                } else if (isTerminalFailure(resultCode)) {
                    // Conditional update, never a save of this detached snapshot: a callback
                    // may have settled the row since it was loaded, and SETTLED must not
                    // regress to FAILED.
                    int updated = triggerPaymentRepository.markFailedIfNotSettled(
                            payment.getId(), failedStatus(result.getResultDesc()), BusinessTime.nowEat());
                    if (updated == 0) {
                        log.info("STK query failure for {} ignored: payment already settled", payment.getCheckoutRequestId());
                    }
                }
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

    /** status is varchar(50). */
    static String failedStatus(String resultDesc) {
        String s = "FAILED: " + (resultDesc == null ? "" : resultDesc);
        return s.length() > 50 ? s.substring(0, 50) : s;
    }

    private boolean isTerminalFailure(int resultCode) {
        return resultCode != 0 && resultCode != 9999;
    }

    private MpesaCallbackDto synthesizeCallback(String checkoutRequestId, StkPushQueryResponseDto result) {
        MpesaCallbackDto.StkCallback stkCallback = new MpesaCallbackDto.StkCallback();
        stkCallback.setCheckoutRequestID(checkoutRequestId);
        stkCallback.setResultCode(result.getResultCode());
        stkCallback.setResultDesc(result.getResultDesc());
        if (result.getCallbackMetadata() != null && result.getCallbackMetadata().getItem() != null) {
            List<MpesaCallbackDto.CallbackItem> items = new ArrayList<>();
            for (StkPushQueryResponseDto.CallbackItem sourceItem : result.getCallbackMetadata().getItem()) {
                MpesaCallbackDto.CallbackItem item = new MpesaCallbackDto.CallbackItem();
                item.setName(sourceItem.getName());
                item.setValue(sourceItem.getValue());
                items.add(item);
            }
            MpesaCallbackDto.CallbackMetadata metadata = new MpesaCallbackDto.CallbackMetadata();
            metadata.setItem(items);
            stkCallback.setCallbackMetadata(metadata);
        }
        MpesaCallbackDto.Body body = new MpesaCallbackDto.Body();
        body.setStkCallback(stkCallback);
        MpesaCallbackDto callback = new MpesaCallbackDto();
        callback.setBody(body);
        return callback;
    }
}
