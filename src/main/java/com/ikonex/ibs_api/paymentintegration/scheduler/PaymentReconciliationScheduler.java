package com.ikonex.ibs_api.paymentintegration.scheduler;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.HotspotProvisioningEventListener;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.paymentintegration.service.UnifiedPaymentCallbackService;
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

    @Value("${mpesa.reconciliation.time-window-minutes:30}")
    private int reconciliationTimeWindowMinutes;

    @Value("${hotspot.provisioning.retry-window-minutes:60}")
    private int provisioningRetryWindowMinutes;

    @Scheduled(fixedDelayString = "${mpesa.reconciliation.fixed-delay-ms:120000}")
    public void reconcileStuckPayments() {
        LocalDateTime endTime = LocalDateTime.now().minusMinutes(2);
        LocalDateTime startTime = endTime.minusMinutes(reconciliationTimeWindowMinutes);

        List<TriggerPayment> payments = triggerPaymentRepository.findPendingPaymentsInTimeWindow(
                List.of("INITIATING", "PENDING", "PENDING_USER_PIN"), startTime, endTime);

        for (TriggerPayment payment : payments) {
            if (payment.getCheckoutRequestId() == null || payment.getCheckoutRequestId().isBlank()) {
                continue; // no accepted request exists to query
            }
            try {
                StkPushQueryResponseDto result = mpesaService.queryStkPush(payment.getCheckoutRequestId());
                Integer resultCode = result.getResultCode();
                if (resultCode == null) {
                    log.debug("STK query for {} is not final yet: {}", payment.getCheckoutRequestId(), result.getResponseDescription());
                } else if (resultCode == 0) {
                    callbackService.processCallback(synthesizeCallback(payment.getCheckoutRequestId(), result));
                    log.warn("Recovered successful payment {} through STK reconciliation", payment.getCheckoutRequestId());
                } else if (isTerminalFailure(resultCode)) {
                    payment.setIssuccessfull(false);
                    payment.setStatus("FAILED: " + result.getResultDesc());
                    triggerPaymentRepository.save(payment);
                }
            } catch (Exception e) {
                log.error("STK reconciliation failed for {}", payment.getCheckoutRequestId(), e);
            }
        }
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

        for (TriggerPayment payment : payments) {
            if (payment.getSessionId() == null) {
                continue; // legacy /trigger-payment rows have no session to activate
            }
            if (hotspotProvisioningEventListener.provision(payment.getId())) {
                log.warn("Recovered unprovisioned hotspot payment {} (was {})", payment.getId(), payment.getStatus());
            }
        }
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
