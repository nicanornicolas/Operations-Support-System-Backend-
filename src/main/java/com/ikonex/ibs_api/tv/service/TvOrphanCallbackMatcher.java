package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import com.ikonex.ibs_api.paymentintegration.entity.OrphanedMpesaCallback;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.OrphanedMpesaCallbackRepository;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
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
 *       that callback;</li>
 *   <li>no payment already owns the callback's checkout id, and an STK query with the
 *       payment's company credentials confirms that checkout was paid (ResultCode 0).
 *       The callback body alone is never trusted.</li>
 * </ol>
 * Only {@code INITIATION_UNKNOWN} payments are candidates (see
 * {@link TvPrepaymentService#attachCheckoutWithRetry}).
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
    private final com.ikonex.ibs_api.paymentintegration.service.PaymentCallbackGateway paymentCallbackGateway;
    private final MpesaService mpesaService;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyWork companyWork;
    private final com.ikonex.ibs_api.platform.tenancy.TenantRegistry tenantRegistry;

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

    /**
     * Linked earlier but not settled (the replay threw: DB blip, provisioning error).
     * Retried by state, every sweep, for 3 x lookback: the reconciliation scheduler only
     * looks at payments 2-32 minutes old, so nothing else would finish these.
     *
     * @return number of settlements replayed
     */
    int resumeLinkedSettlements() {
        int replayed = 0;
        for (OrphanedMpesaCallback c : orphanRepository.findByMatchStateAndReceivedAtAfter(
                MATCH_AUTO, BusinessTime.nowEat().minusHours(lookbackHours * 3))) {
            if (c.getMatchedPaymentId() == null) {
                continue;
            }
            TriggerPayment payment = triggerPaymentRepository.findById(c.getMatchedPaymentId()).orElse(null);
            if (payment == null || Boolean.TRUE.equals(payment.getIssuccessfull())
                    || !c.getCheckoutRequestId().equals(payment.getCheckoutRequestId())) {
                continue;
            }
            try {
                paymentCallbackGateway.process(synthesize(c));
                replayed++;
            } catch (Exception e) {
                log.error("[TV-ORPHAN] Settlement replay for linked payment {} failed again",
                        payment.getTransactionReference(), e);
            }
        }
        return replayed;
    }

    /** @return number of payments linked automatically */
    public int matchOnce() {
        resumeLinkedSettlements();
        LocalDateTime after = BusinessTime.nowEat().minusHours(lookbackHours);
        // Only INITIATION_UNKNOWN: set when the STK outcome was unknown AND when an accepted
        // checkout id could not be saved. PENDING_USER_PIN without a checkout id is a push
        // still in flight (or a hotspot row); linking one would steal another payment's callback.
        List<TriggerPayment> open = new ArrayList<>(triggerPaymentRepository.findByStatusAndCheckoutRequestIdIsNullAndDatecreatedAfter(
                TvPrepaymentService.STATUS_INITIATION_UNKNOWN, after));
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
        // Already owned (e.g. a previous sweep attached it but failed to mark the orphan):
        // never give one checkout id to two payments.
        if (triggerPaymentRepository.findByCheckoutRequestId(callback.getCheckoutRequestId()).isPresent()) {
            log.error("[TV-ORPHAN] Callback {} already belongs to a payment; not linking it to {}",
                    callback.getCheckoutRequestId(), payment.getTransactionReference());
            return false;
        }
        // Orphans arrive on an endpoint whose origin cannot be proven here, so the callback
        // body is only evidence. Safaricom must confirm, with this payment's company
        // credentials (so its shortcode), that the checkout exists and was paid.
        if (!confirmedBySafaricom(callback, payment)) {
            return false;
        }
        java.util.UUID tenantId = companyOf(payment);
        if (tenantId == null) {
            return false;
        }
        int attached = companyWork.callUnder(tenantId, "tv-orphan:link", () -> triggerPaymentRepository.attachCheckoutRequestId(
                payment.getId(), callback.getCheckoutRequestId(), null, "PENDING_USER_PIN", BusinessTime.nowEat()));
        if (attached != 1) {
            return false;
        }
        callback.setMatchState(MATCH_AUTO);
        callback.setMatchedPaymentId(payment.getId());
        orphanRepository.save(callback);
        log.warn("[TV-ORPHAN] Linked orphaned callback {} to payment {} ({}); replaying settlement",
                callback.getCheckoutRequestId(), payment.getId(), payment.getTransactionReference());
        try {
            paymentCallbackGateway.process(synthesize(callback));
        } catch (Exception e) {
            // The checkout id is stored now, so the STK-query sweep and support can finish it.
            log.error("[TV-ORPHAN] Settlement replay failed for payment {}", payment.getId(), e);
        }
        return true;
    }

    private boolean confirmedBySafaricom(OrphanedMpesaCallback callback, TriggerPayment payment) {
        StkPushQueryResponseDto query;
        try {
            query = mpesaService.queryStkPush(callback.getCheckoutRequestId(), payment.getCompanyId());
        } catch (Exception e) {
            // Transient (Daraja down) or not ours: try again next sweep, never link unproven.
            log.warn("[TV-ORPHAN] STK query for {} failed; not linking this sweep: {}",
                    callback.getCheckoutRequestId(), e.getMessage());
            return false;
        }
        if (query == null || query.getResultCode() == null || query.getResultCode() != 0) {
            log.error("[TV-ORPHAN] Callback {} not confirmed paid by STK query (resultCode={}); not linking to {}",
                    callback.getCheckoutRequestId(), query == null ? null : query.getResultCode(),
                    payment.getTransactionReference());
            return false;
        }
        return true;
    }

    private void park(TriggerPayment payment, List<OrphanedMpesaCallback> candidates) {
        java.util.UUID tenantId = companyOf(payment);
        if (tenantId != null) {
            companyWork.callUnder(tenantId, "tv-orphan:park", () -> triggerPaymentRepository.flagForReview(payment.getId(), AMBIGUOUS));
        }
        for (OrphanedMpesaCallback c : candidates) {
            if (c.getMatchState() == null) {
                c.setMatchState(MATCH_AMBIGUOUS);
                orphanRepository.save(c);
            }
        }
        log.error("[TV-ORPHAN] Ambiguous orphan match for payment {} ({} candidate callbacks); parked for support",
                payment.getTransactionReference(), candidates.size());
    }

    /**
     * The sweep reads every company's payments in platform scope, which writes nothing under
     * row security: a payment is changed only under its own company.
     */
    private java.util.UUID companyOf(TriggerPayment payment) {
        java.util.UUID tenantId = payment.getCompanyId() == null ? null : tenantRegistry.getId(payment.getCompanyId());
        if (tenantId == null) {
            log.error("[TV-ORPHAN] Payment {} has no known company ({}); left for support",
                    payment.getTransactionReference(), payment.getCompanyId());
        }
        return tenantId;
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
