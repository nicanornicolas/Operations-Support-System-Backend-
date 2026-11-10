package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Asks Safaricom how an M-Pesa prompt ended (STK Push Query) and settles the payment as its
 * callback would have. Used by the recovery sweep for callbacks that never came, and while the
 * customer waits on the portal: Safaricom's callback can take many seconds, and the sweep only
 * looks at prompts older than two minutes, so a customer who had already entered the PIN sat
 * without internet and often paid again.
 */
@Slf4j
@Service
public class StkStatusCheck {

    private static final Set<String> WAITING = Set.of("INITIATING", "PENDING", "PENDING_USER_PIN");
    static final int MAX_TRACKED = 5_000;

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final MpesaService mpesaService;
    private final UnifiedPaymentCallbackService callbackService;
    private final long firstAfterMillis;
    private final long everyMillis;
    private final LongSupplier clock;
    private final Map<UUID, Long> lastAsked = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public StkStatusCheck(TriggerPaymentRepository triggerPaymentRepository, MpesaService mpesaService,
                          UnifiedPaymentCallbackService callbackService,
                          @Value("${mpesa.stk-check.first-after-seconds:8}") long firstAfterSeconds,
                          @Value("${mpesa.stk-check.every-seconds:6}") long everySeconds) {
        this(triggerPaymentRepository, mpesaService, callbackService, firstAfterSeconds, everySeconds,
                System::currentTimeMillis);
    }

    StkStatusCheck(TriggerPaymentRepository triggerPaymentRepository, MpesaService mpesaService,
                   UnifiedPaymentCallbackService callbackService, long firstAfterSeconds, long everySeconds,
                   LongSupplier clock) {
        this.triggerPaymentRepository = triggerPaymentRepository;
        this.mpesaService = mpesaService;
        this.callbackService = callbackService;
        this.firstAfterMillis = firstAfterSeconds * 1000L;
        this.everyMillis = everySeconds * 1000L;
        this.clock = clock;
    }

    /**
     * While the customer waits on the portal for a pending purchase: once the prompt is a few
     * seconds old, ask Safaricom at most every few seconds. Never throws: the portal keeps waiting
     * for the callback as before.
     */
    public void checkWhileWaiting(Long sessionId) {
        if (sessionId == null) {
            return;
        }
        try {
            triggerPaymentRepository.findFirstBySessionIdOrderByUpdatedAtDesc(sessionId)
                    .filter(this::waitingLongEnough)
                    .ifPresent(this::check);
        } catch (RuntimeException e) {
            log.warn("[STK-CHECK] Status check for session {} failed: {}", sessionId, e.getMessage());
        }
    }

    private boolean waitingLongEnough(TriggerPayment payment) {
        if (!WAITING.contains(payment.getStatus()) || payment.getCheckoutRequestId() == null
                || payment.getCheckoutRequestId().isBlank() || payment.getDatecreated() == null) {
            return false;
        }
        long now = clock.getAsLong();
        long ageMillis = java.time.Duration.between(payment.getDatecreated(), BusinessTime.nowEat()).toMillis();
        if (ageMillis < firstAfterMillis) {
            return false;
        }
        if (lastAsked.size() > MAX_TRACKED) {
            lastAsked.clear();
        }
        Long previous = lastAsked.get(payment.getId());
        if (previous != null && now - previous < everyMillis) {
            return false;
        }
        lastAsked.put(payment.getId(), now);
        return true;
    }

    /** Asks once and acts on a final answer: settles a paid prompt, marks a refused or failed one. */
    public void check(TriggerPayment payment) {
        StkPushQueryResponseDto result = mpesaService.queryStkPush(payment.getCheckoutRequestId(), payment.getCompanyId());
        Integer resultCode = result.getResultCode();
        if (resultCode == null) {
            log.debug("STK query for {} is not final yet: {}", payment.getCheckoutRequestId(), result.getResponseDescription());
        } else if (resultCode == 0) {
            callbackService.processCallback(synthesizeCallback(payment.getCheckoutRequestId(), result));
            lastAsked.remove(payment.getId());
            log.warn("Settled payment {} through an STK status query", payment.getCheckoutRequestId());
        } else if (isTerminalFailure(resultCode)) {
            // Conditional update, never a save of this detached snapshot: a callback may have
            // settled the row since it was loaded, and SETTLED must not regress to FAILED.
            int updated = triggerPaymentRepository.markFailedIfNotSettled(
                    payment.getId(), failedStatus(result.getResultDesc()), BusinessTime.nowEat());
            lastAsked.remove(payment.getId());
            if (updated == 0) {
                log.info("STK query failure for {} ignored: payment already settled", payment.getCheckoutRequestId());
            }
        }
    }

    /** status is varchar(50). */
    public static String failedStatus(String resultDesc) {
        String s = "FAILED: " + (resultDesc == null ? "" : resultDesc);
        return s.length() > 50 ? s.substring(0, 50) : s;
    }

    /** 9999 = the prompt is still being processed. */
    static boolean isTerminalFailure(int resultCode) {
        return resultCode != 0 && resultCode != 9999;
    }

    static MpesaCallbackDto synthesizeCallback(String checkoutRequestId, StkPushQueryResponseDto result) {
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
