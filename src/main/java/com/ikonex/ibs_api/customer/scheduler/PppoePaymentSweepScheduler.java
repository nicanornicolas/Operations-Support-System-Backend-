package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Settles or fails PPPoE payments left PENDING because M-Pesa's callback never arrived.
 * <p>
 * For each PENDING payment older than {@code min-age-minutes} the sweep asks M-Pesa for the real
 * outcome of the STK request (the same query the hotspot recovery uses):
 * <ul>
 *   <li>paid: settles it through {@link PaymentService#handleCallback}, the path a callback takes
 *       (row lock plus "already COMPLETED" check, so a late callback cannot double renew);</li>
 *   <li>refused, cancelled or timed out on the phone: FAILED;</li>
 *   <li>not final, or a result code this job does not know: left PENDING until
 *       {@code timeout-minutes} has passed, then FAILED (an in-flight code must never fail a payment
 *       the customer is still paying);</li>
 *   <li>no CheckoutRequestID: the prompt never reached M-Pesa, so FAILED;</li>
 *   <li>the query or the settlement failed (M-Pesa unreachable, credentials missing, an error while
 *       renewing): left alone and retried every run, until the row is older than
 *       {@code error-grace-hours}, then FAILED so it does not loop forever.</li>
 * </ul>
 * M-Pesa's STK query normally answers only ResultCode and ResultDesc, with no receipt number.
 * A confirmed-paid answer without a receipt is settled under a provisional receipt
 * ({@code STKQ-<CheckoutRequestID>}) so the customer is reconnected and the money is booked. If the
 * real callback arrives later, {@link PaymentService#handleCallback} swaps in the real receipt; if
 * it never does, the real receipt shows up unmatched in the Daraja reconciliation, which is the
 * manual follow-up.
 * A callback that arrives after a row was failed still completes it ({@code completePayment}
 * does not look at the earlier status).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PppoePaymentSweepScheduler {

    private static final long LOCK_ID = 2026100901L;
    /**
     * Result codes that end a payment for good: 1 insufficient funds, 1001 subscriber busy, 1019 expired,
     * 1025 prompt could not be sent, 1032 cancelled on the phone, 1037 phone unreachable / timed out,
     * 2001 wrong PIN. Anything else non-zero (including 4999 and 9999 "still being processed") is treated as
     * not final, so a payment the customer is still completing is never failed on an unknown code.
     */
    private static final java.util.Set<Integer> FINAL_FAILURES = java.util.Set.of(1, 1001, 1019, 1025, 1032, 1037, 2001);

    enum Verdict { SETTLE, FAIL, WAIT }

    private final PppoePaymentRepository pppoePaymentRepository;
    private final MpesaService mpesaService;
    private final PaymentService paymentService;
    private final TenantRunner tenantRunner;
    private final JdbcTemplate jdbcTemplate;

    /** A prompt needs time on the phone before its outcome can be asked for. */
    @Value("${pppoe.payment-sweep.min-age-minutes:3}")
    private int minAgeMinutes;

    /** After this long an answer of "not final" is treated as failed. */
    @Value("${pppoe.payment-sweep.timeout-minutes:30}")
    private int timeoutMinutes;

    /** M-Pesa queries one company may use per run; the rest wait for the next run. */
    @Value("${pppoe.payment-sweep.max-queries-per-run:200}")
    private int maxQueriesPerRun;

    /** A payment the sweep cannot resolve because of errors is failed once it is this old. */
    @Value("${pppoe.payment-sweep.error-grace-hours:24}")
    private int errorGraceHours;

    @Scheduled(fixedDelayString = "${pppoe.payment-sweep.fixed-delay-ms:120000}",
            initialDelayString = "${pppoe.payment-sweep.initial-delay-ms:60000}")
    public void sweepPendingPayments() {
        if (!tryLock()) {
            log.info("[PPPOE-SWEEP] skipped: another instance holds the lock");
            return;
        }
        try {
            tenantRunner.forEachTenant("job:pppoe-payment-sweep", this::sweepCompany);
        } finally {
            unlock();
        }
    }

    void sweepCompany(Company company) {
        LocalDateTime now = BusinessTime.nowEat();
        List<PppoePayment> pending = pppoePaymentRepository.findByStatusAndTenantIdAndCreatedAtBeforeOrderByCreatedAtAsc(
                PppoePaymentStatus.PENDING, company.getId(), now.minusMinutes(minAgeMinutes));
        int queries = 0;
        boolean stopped = false;
        for (PppoePayment payment : pending) {
            try {
                boolean needsMpesa = payment.getCheckoutRequestId() != null && !payment.getCheckoutRequestId().isBlank();
                if (needsMpesa && (stopped || queries >= maxQueriesPerRun)) {
                    // M-Pesa cannot be asked (credentials) or this run's budget is spent: only age-out applies
                    if (stopped) {
                        failIfStale(payment, now, "M-Pesa could not be queried for this company");
                    }
                    continue;
                }
                if (needsMpesa) {
                    queries++;
                }
                if (sweepOne(company.getCode(), payment, now) == Outcome.STOP_COMPANY && !stopped) {
                    stopped = true;
                    log.warn("[PPPOE-SWEEP] company {} stopped for this run: M-Pesa cannot be queried for it", company.getCode());
                }
            } catch (RuntimeException e) {
                log.error("[PPPOE-SWEEP] payment {} could not be swept: {}", payment.getId(), e.toString());
            }
        }
    }

    enum Outcome { DONE, STOP_COMPANY }

    Outcome sweepOne(String companyCode, PppoePayment payment, LocalDateTime now) {
        String checkoutRequestId = payment.getCheckoutRequestId();
        if (checkoutRequestId == null || checkoutRequestId.isBlank()) {
            fail(payment, now, "no CheckoutRequestID, the prompt never reached M-Pesa");
            return Outcome.DONE;
        }
        StkPushQueryResponseDto result;
        try {
            result = mpesaService.queryStkPush(checkoutRequestId, companyCode);
        } catch (ApiException | IllegalStateException e) {
            // configuration (no or unreadable M-Pesa credentials for this company): every payment of it fails the same way
            log.warn("[PPPOE-SWEEP] cannot query M-Pesa for company {}: {}", companyCode, e.getMessage());
            failIfStale(payment, now, "M-Pesa could not be queried: " + e.getMessage());
            return Outcome.STOP_COMPANY;
        } catch (RuntimeException e) {
            log.warn("[PPPOE-SWEEP] STK query for {} failed, will retry: {}", checkoutRequestId, e.getMessage());
            failIfStale(payment, now, "M-Pesa could not be queried: " + e.getMessage());
            return Outcome.DONE;
        }
        boolean agedOut = payment.getCreatedAt() != null
                && payment.getCreatedAt().isBefore(now.minusMinutes(timeoutMinutes));
        switch (verdict(result.getResultCode(), agedOut)) {
            case SETTLE -> settle(payment, checkoutRequestId, result, now);
            case FAIL -> fail(payment, now, "M-Pesa result " + result.getResultCode() + ": " + result.getResultDesc());
            case WAIT -> log.debug("[PPPOE-SWEEP] {} not final yet: {}", checkoutRequestId, result.getResponseDescription());
        }
        return Outcome.DONE;
    }

    private void settle(PppoePayment payment, String checkoutRequestId, StkPushQueryResponseDto result, LocalDateTime now) {
        boolean receipt = hasReceipt(result);
        try {
            paymentService.handleCallback(synthesizeCallback(checkoutRequestId, result));
        } catch (RuntimeException e) {
            log.error("[PPPOE-SWEEP] payment {} ({}) is paid but could not be settled: {}", payment.getId(), checkoutRequestId, e.toString());
            if (isStale(payment, now)) {
                log.error("[PPPOE-SWEEP] PAID_UNSETTLED payment {} ({}) amount {} is PAID per M-Pesa but cannot be settled and is now "
                        + "marked FAILED: reconcile it by hand", payment.getId(), checkoutRequestId, payment.getAmount());
            }
            failIfStale(payment, now, "paid but could not be settled: " + e.getMessage());
            return;
        }
        log.warn("[PPPOE-SWEEP] recovered paid payment {} ({}) with no callback{}", payment.getId(), checkoutRequestId,
                receipt ? "" : " under provisional receipt " + provisionalReceipt(checkoutRequestId));
    }

    private boolean isStale(PppoePayment payment, LocalDateTime now) {
        return payment.getCreatedAt() != null && payment.getCreatedAt().isBefore(now.minusHours(errorGraceHours));
    }

    /** Errors never fail a payment quickly (it may be paid), only after {@code error-grace-hours}. */
    private void failIfStale(PppoePayment payment, LocalDateTime now, String reason) {
        if (isStale(payment, now)) {
            fail(payment, now, reason + " (older than " + errorGraceHours + "h)");
        }
    }

    /** What to do with a payment given M-Pesa's answer. Pure, so it is tested without M-Pesa. */
    static Verdict verdict(Integer resultCode, boolean agedOut) {
        if (resultCode != null && resultCode == 0) {
            return Verdict.SETTLE;
        }
        if (resultCode != null && FINAL_FAILURES.contains(resultCode)) {
            return Verdict.FAIL;
        }
        return agedOut ? Verdict.FAIL : Verdict.WAIT;
    }

    private void fail(PppoePayment payment, LocalDateTime now, String reason) {
        int updated = pppoePaymentRepository.markFailedIfPending(payment.getId(), now);
        if (updated == 0) {
            log.info("[PPPOE-SWEEP] payment {} left alone: it is no longer PENDING", payment.getId());
        } else {
            log.warn("[PPPOE-SWEEP] payment {} marked FAILED: {}", payment.getId(), reason);
        }
    }

    static boolean hasReceipt(StkPushQueryResponseDto result) {
        if (result.getCallbackMetadata() == null || result.getCallbackMetadata().getItem() == null) {
            return false;
        }
        return result.getCallbackMetadata().getItem().stream()
                .anyMatch(i -> "MpesaReceiptNumber".equals(i.getName())
                        && i.getValue() != null && !String.valueOf(i.getValue()).isBlank());
    }

    static String provisionalReceipt(String checkoutRequestId) {
        String receipt = "STKQ-" + checkoutRequestId;
        return receipt.length() > 100 ? receipt.substring(0, 100) : receipt;
    }

    MpesaCallbackDto synthesizeCallback(String checkoutRequestId, StkPushQueryResponseDto result) {
        MpesaCallbackDto.StkCallback stkCallback = new MpesaCallbackDto.StkCallback();
        stkCallback.setCheckoutRequestID(checkoutRequestId);
        stkCallback.setResultCode(result.getResultCode());
        stkCallback.setResultDesc(result.getResultDesc());
        if (result.getCallbackMetadata() != null && result.getCallbackMetadata().getItem() != null) {
            List<MpesaCallbackDto.CallbackItem> items = new ArrayList<>();
            for (StkPushQueryResponseDto.CallbackItem source : result.getCallbackMetadata().getItem()) {
                MpesaCallbackDto.CallbackItem item = new MpesaCallbackDto.CallbackItem();
                item.setName(source.getName());
                item.setValue(source.getValue());
                items.add(item);
            }
            MpesaCallbackDto.CallbackMetadata metadata = new MpesaCallbackDto.CallbackMetadata();
            metadata.setItem(items);
            stkCallback.setCallbackMetadata(metadata);
        }
        if (result.getResultCode() != null && result.getResultCode() == 0 && !hasReceipt(result)) {
            MpesaCallbackDto.CallbackItem item = new MpesaCallbackDto.CallbackItem();
            item.setName("MpesaReceiptNumber");
            item.setValue(provisionalReceipt(checkoutRequestId));
            MpesaCallbackDto.CallbackMetadata metadata = stkCallback.getCallbackMetadata() != null
                    ? stkCallback.getCallbackMetadata() : new MpesaCallbackDto.CallbackMetadata();
            List<MpesaCallbackDto.CallbackItem> items = metadata.getItem() != null
                    ? new ArrayList<>(metadata.getItem()) : new ArrayList<>();
            items.add(item);
            metadata.setItem(items);
            stkCallback.setCallbackMetadata(metadata);
        }
        MpesaCallbackDto.Body body = new MpesaCallbackDto.Body();
        body.setStkCallback(stkCallback);
        MpesaCallbackDto callback = new MpesaCallbackDto();
        callback.setBody(body);
        return callback;
    }

    private boolean tryLock() {
        try {
            Boolean locked = jdbcTemplate.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, LOCK_ID);
            return Boolean.TRUE.equals(locked);
        } catch (Exception ex) {
            log.warn("[PPPOE-SWEEP] advisory lock unavailable, running without distributed lock: {}", ex.getMessage());
            return true;
        }
    }

    private void unlock() {
        try {
            jdbcTemplate.queryForObject("SELECT pg_advisory_unlock(?)", Boolean.class, LOCK_ID);
        } catch (Exception ex) {
            log.warn("[PPPOE-SWEEP] advisory unlock failed: {}", ex.getMessage());
        }
    }
}
