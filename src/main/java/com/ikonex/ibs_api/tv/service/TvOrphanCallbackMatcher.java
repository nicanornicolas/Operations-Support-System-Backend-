package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.entity.OrphanedMpesaCallback;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.OrphanedMpesaCallbackRepository;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.UnifiedPaymentCallbackService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Links successful M-Pesa callbacks that arrived for no known checkout id
 * ({@code orphaned_mpesa_callbacks}) to TV payments that never stored one
 * (STK outcome unknown, or the checkout-id write failed).
 * <p>
 * Matching rule (exact and unique, otherwise nothing is settled automatically):
 * <ol>
 *   <li>callback: ResultCode 0, not yet matched, payer phone equal to the payment's
 *       normalized payer phone, amount equal to the payment amount (scale 2), received
 *       within [payment.datecreated, datecreated + {@code tv.orphan-match.window-minutes}]
 *       (default 10; STK prompts expire in about 1-2 minutes);</li>
 *   <li>exactly one callback matches the payment AND exactly one open payment matches
 *       that callback.</li>
 * </ol>
 * A unique match stores the checkout id on the payment and replays the callback
 * through {@link UnifiedPaymentCallbackService#processCallback}, i.e. the normal
 * settlement path (ledger, TV provisioning). Any other result marks the payment
 * {@code ORPHAN_MATCH_AMBIGUOUS} (status shows pendingReason UNDER_REVIEW) and the
 * callbacks {@code AMBIGUOUS}, for support to resolve by hand. Payments are looked at
 * for {@code tv.orphan-match.lookback-hours} (default 24).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TvOrphanCallbackMatcher {

    public static final String AMBIGUOUS = "ORPHAN_MATCH_AMBIGUOUS";
    static final String MATCH_AUTO = "AUTO_LINKED";
    static final String MATCH_AMBIGUOUS = "AMBIGUOUS";

    private final TriggerPaymentRepository triggerPaymentRepository;
    private final OrphanedMpesaCallbackRepository orphanRepository;
    private final UnifiedPaymentCallbackService callbackService;

    @Value("${tv.orphan-match.window-minutes:10}")
    long windowMinutes = 10;

    @Value("${tv.orphan-match.lookback-hours:24}")
    long lookbackHours = 24;

    @Scheduled(fixedDelayString = "${tv.orphan-match.delay-ms:300000}", initialDelayString = "${tv.orphan-match.initial-delay-ms:120000}")
    public void sweep() {
        try {
            matchOnce();
        } catch (Exception e) {
            log.error("[TV-ORPHAN] Orphan callback matching failed", e);
        }
    }

    /** @return number of payments linked automatically */
    public int matchOnce() {
        LocalDateTime after = BusinessTime.nowEat().minusHours(lookbackHours);
        List<TriggerPayment> open = new ArrayList<>();
        open.addAll(triggerPaymentRepository.findByStatusAndCheckoutRequestIdIsNullAndDatecreatedAfter(
                TvPrepaymentService.STATUS_INITIATION_UNKNOWN, after));
        open.addAll(triggerPaymentRepository.findByStatusAndCheckoutRequestIdIsNullAndDatecreatedAfter(
                "PENDING_USER_PIN", after));
        open.removeIf(p -> Boolean.TRUE.equals(p.getIssuccessfull()) || p.getAmount() == null
                || p.getCustomerNumber() == null || p.getDatecreated() == null);

        int linked = 0;
        for (TriggerPayment payment : open) {
            BigDecimal amount = payment.getAmount().setScale(2, RoundingMode.HALF_UP);
            List<OrphanedMpesaCallback> candidates = orphanRepository.findUnmatchedSuccess(
                    payment.getCustomerNumber(), amount, payment.getDatecreated(),
                    payment.getDatecreated().plusMinutes(windowMinutes));
            if (candidates.isEmpty()) {
                continue;
            }
            if (candidates.size() > 1) {
                park(payment, candidates);
                continue;
            }
            OrphanedMpesaCallback callback = candidates.get(0);
            long rivals = open.stream().filter(p -> matches(p, callback)).count();
            if (rivals != 1) {
                park(payment, candidates);
                continue;
            }
            if (link(payment, callback)) {
                linked++;
            }
        }
        return linked;
    }

    private boolean matches(TriggerPayment p, OrphanedMpesaCallback c) {
        return c.getPayerPhone() != null && c.getPayerPhone().equals(p.getCustomerNumber())
                && c.getAmount() != null && p.getAmount() != null
                && c.getAmount().compareTo(p.getAmount()) == 0
                && !c.getReceivedAt().isBefore(p.getDatecreated())
                && !c.getReceivedAt().isAfter(p.getDatecreated().plusMinutes(windowMinutes));
    }

    private boolean link(TriggerPayment payment, OrphanedMpesaCallback callback) {
        int attached = triggerPaymentRepository.attachCheckoutRequestId(payment.getId(), callback.getCheckoutRequestId(),
                null, "PENDING_USER_PIN", BusinessTime.nowEat());
        if (attached != 1) {
            return false;
        }
        callback.setMatchState(MATCH_AUTO);
        callback.setMatchedPaymentId(payment.getId());
        orphanRepository.save(callback);
        log.warn("[TV-ORPHAN] Linked orphaned callback {} to payment {} ({}); replaying settlement",
                callback.getCheckoutRequestId(), payment.getId(), payment.getTransactionReference());
        try {
            callbackService.processCallback(synthesize(callback));
        } catch (Exception e) {
            // The checkout id is stored now, so the STK-query sweep and support can finish it.
            log.error("[TV-ORPHAN] Settlement replay failed for payment {}", payment.getId(), e);
        }
        return true;
    }

    private void park(TriggerPayment payment, List<OrphanedMpesaCallback> candidates) {
        triggerPaymentRepository.flagForReview(payment.getId(), AMBIGUOUS);
        for (OrphanedMpesaCallback c : candidates) {
            if (c.getMatchState() == null) {
                c.setMatchState(MATCH_AMBIGUOUS);
                orphanRepository.save(c);
            }
        }
        log.error("[TV-ORPHAN] Ambiguous orphan match for payment {} ({} candidate callbacks); parked for support",
                payment.getTransactionReference(), candidates.size());
    }

    static MpesaCallbackDto synthesize(OrphanedMpesaCallback c) {
        List<MpesaCallbackDto.CallbackItem> items = new ArrayList<>();
        items.add(item("Amount", c.getAmount()));
        if (c.getMpesaReceipt() != null) {
            items.add(item("MpesaReceiptNumber", c.getMpesaReceipt()));
        }
        if (c.getPayerPhone() != null) {
            items.add(item("PhoneNumber", c.getPayerPhone()));
        }
        MpesaCallbackDto.CallbackMetadata md = new MpesaCallbackDto.CallbackMetadata();
        md.setItem(items);
        MpesaCallbackDto.StkCallback cb = new MpesaCallbackDto.StkCallback();
        cb.setCheckoutRequestID(c.getCheckoutRequestId());
        cb.setResultCode(0);
        cb.setResultDesc(c.getResultDesc());
        cb.setCallbackMetadata(md);
        MpesaCallbackDto.Body body = new MpesaCallbackDto.Body();
        body.setStkCallback(cb);
        MpesaCallbackDto dto = new MpesaCallbackDto();
        dto.setBody(body);
        return dto;
    }

    private static MpesaCallbackDto.CallbackItem item(String name, Object value) {
        MpesaCallbackDto.CallbackItem i = new MpesaCallbackDto.CallbackItem();
        i.setName(name);
        i.setValue(value);
        return i;
    }
}
