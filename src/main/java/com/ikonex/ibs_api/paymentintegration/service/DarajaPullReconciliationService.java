package com.ikonex.ibs_api.paymentintegration.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

@Service
@Slf4j
public class DarajaPullReconciliationService {

    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final DarajaReconciliationService darajaReconciliationService;
    private final Clock clock;

    /**
     * Autowired explicitly because this class has two constructors. Without this Spring
     * cannot choose between them and falls back to a no-arg constructor, which does not
     * exist -- the context then fails with
     * {@code NoSuchMethodException: DarajaPullReconciliationService.<init>()}.
     * That reached production because every test constructs this class with {@code new},
     * so nothing ever exercised autowiring. The @Autowired annotation is what tells Spring
     * this is the injection point.
     */
    @Autowired
    public DarajaPullReconciliationService(DarajaReconciliationService darajaReconciliationService) {
        this(darajaReconciliationService, Clock.system(EAT_ZONE));
    }

    /** Test seam: a fixed clock makes the "which calendar day" assertion deterministic. */
    DarajaPullReconciliationService(DarajaReconciliationService darajaReconciliationService, Clock clock) {
        this.darajaReconciliationService = darajaReconciliationService;
        this.clock = clock;
    }

    /**
     * Reconciles YESTERDAY and TODAY in East Africa Time, newest last.
     *
     * Why both, and why in this order:
     *
     * - Today is the day the sweep exists for: lost webhooks are healed within the hour.
     * - Yesterday must be swept too. M-Pesa callbacks and Daraja's own records settle late:
     *   a customer paying at 23:50 EAT routinely appears in Safaricom's Pull only after
     *   midnight, so a today-only window strands it forever. Yesterday is swept FIRST so
     *   that, if one window must fail, the incomplete day is the one already closed.
     *
     * Older days stay reachable on demand via MpesaPullTriggerController's targetDate, which
     * is the backfill path. Widening the automated window further would re-sweep settled days
     * on every hour of every day.
     *
     * The two days are reconciled independently: a failure on one does not prevent the
     * other, because losing a whole day of reconciliation to one transient Safaricom error
     * is worse than reporting a partial run.
     */
    public void reconcilePullTransactions() {
        log.info("[Daraja] Starting pull reconciliation");
        // withZone, not the clock's own zone: the business day is Nairobi's calendar day,
        // so the zone is pinned here rather than inherited from the JVM default.
        LocalDate today = LocalDate.now(clock.withZone(EAT_ZONE));
        LocalDate yesterday = today.minusDays(1);

        Exception yesterdayFailure = reconcileOneDay(yesterday);
        Exception todayFailure = reconcileOneDay(today);

        // Both days are attempted so one transient Safaricom error cannot cost the other day,
        // but the failure is still surfaced afterwards: swallowing it would make the scheduler
        // report a healthy run while reconciliation was in fact silently dead. Each day is its
        // own transaction inside reconcileWindow, so rethrowing here cannot undo the day that
        // did succeed.
        if (yesterdayFailure != null || todayFailure != null) {
            Exception cause = todayFailure != null ? todayFailure : yesterdayFailure;
            throw new ReconciliationException(
                    "Pull reconciliation failed for " + (yesterdayFailure != null ? yesterday + " and " : "")
                            + (todayFailure != null ? today : yesterday), cause);
        }
    }

    private Exception reconcileOneDay(LocalDate day) {
        try {
            var summary = darajaReconciliationService.reconcileWindow(day);
            log.info("[Daraja] Pull reconciliation completed for {}: {}", day, summary);
            return null;
        } catch (Exception e) {
            log.error("[Daraja] Pull reconciliation failed for {}: {}", day, e.getMessage());
            return e;
        }
    }

    public void reconcileSpecificTransaction(String transactionId) {
        log.info("[Daraja] Reconciling transaction: {}", transactionId);
        try {
            var response = darajaReconciliationService.queryTransactionStatus(transactionId, null);
            log.info("[Daraja] Transaction reconciliation completed: {}", response);
        } catch (Exception e) {
            log.error("[Daraja] Transaction reconciliation failed for {}: {}", transactionId, e.getMessage());
            throw e;
        }
    }
}
