package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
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

    /** null in unit tests of the day logic: the sweep then runs once for all companies, as it used to. */
    private final TenantRunner tenantRunner;
    private final ScopedQueryService scopedQueryService;

    @Autowired
    public DarajaPullReconciliationService(DarajaReconciliationService darajaReconciliationService,
                                           TenantRunner tenantRunner, ScopedQueryService scopedQueryService) {
        this(darajaReconciliationService, Clock.system(EAT_ZONE), tenantRunner, scopedQueryService);
    }

    /** Test seam: a fixed clock makes the "which calendar day" assertion deterministic. */
    DarajaPullReconciliationService(DarajaReconciliationService darajaReconciliationService, Clock clock) {
        this(darajaReconciliationService, clock, null, null);
    }

    DarajaPullReconciliationService(DarajaReconciliationService darajaReconciliationService, Clock clock,
                                    TenantRunner tenantRunner, ScopedQueryService scopedQueryService) {
        this.darajaReconciliationService = darajaReconciliationService;
        this.clock = clock;
        this.tenantRunner = tenantRunner;
        this.scopedQueryService = scopedQueryService;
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

    /** One day, one company at a time. Returns the first failure; the other companies still run. */
    private Exception reconcileOneDay(LocalDate day) {
        if (tenantRunner == null) {
            try {
                var summary = darajaReconciliationService.reconcileWindow(day);
                log.info("[Daraja] Pull reconciliation completed for {}: {}", day, summary);
                return null;
            } catch (Exception e) {
                log.error("[Daraja] Pull reconciliation failed for {}: {}", day, e.getMessage());
                return e;
            }
        }
        Exception[] firstFailure = new Exception[1];
        // each company's transaction starts inside its own binding
        tenantRunner.forEachTenant("job:daraja-pull", company -> {
            try {
                var summary = darajaReconciliationService.reconcileWindow(day, company.getCode());
                log.info("[Daraja] Pull reconciliation completed for {} {}: {}", company.getCode(), day, summary);
            } catch (Exception e) {
                log.error("[Daraja] Pull reconciliation failed for {} {}: {}", company.getCode(), day, e.getMessage());
                if (firstFailure[0] == null) {
                    firstFailure[0] = e;
                }
            }
        });
        return firstFailure[0];
    }

    /**
     * The dashboard's "reconcile this day" action. Staff reconcile their own company only;
     * a SYSADMIN the selected company, or every company one at a time when none is selected.
     * The figures returned are the totals of the companies reconciled.
     */
    public DarajaReconciliationService.ReconciliationSummary reconcileDayForCaller(LocalDate day) {
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);
        if (scope != null) {
            return darajaReconciliationService.reconcileWindow(day, scope);
        }
        // Off the request thread: a web request keeps one database connection, and the company
        // bound to it, from its first query to its end. Each company's run must take its own
        // connection under its own binding, which a separate thread does.
        int[] t = new int[7];
        try {
            java.util.concurrent.CompletableFuture.runAsync(() -> tenantRunner.forEachTenant("daraja-pull:manual", company -> {
                var s = darajaReconciliationService.reconcileWindow(day, company.getCode());
                t[0] += s.totalDaraja(); t[1] += s.totalIbs(); t[2] += s.matched(); t[3] += s.unmatchedInIbs();
                t[4] += s.unmatchedInDaraja(); t[5] += s.ambiguous(); t[6] += s.autoHealedCount();
            })).join();
        } catch (java.util.concurrent.CompletionException ex) {
            throw ex.getCause() instanceof RuntimeException cause ? cause : ex;
        }
        return new DarajaReconciliationService.ReconciliationSummary(day, t[0], t[1], t[2], t[3], t[4], t[5], t[6]);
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
