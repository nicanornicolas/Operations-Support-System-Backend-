package com.ikonex.ibs_api.platform.eod;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlert;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertType;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * End of day, run every night for yesterday (Africa/Nairobi), in the spirit of a core banking
 * EOD:
 * <ol>
 *   <li><b>SUMMARIES</b>: each company's daily payments, sessions, router health and ledger
 *       are rebuilt for the last {@code recompute-days} days (late M-Pesa callbacks, sessions
 *       still open at midnight and late Stop records settle into them), plus any day a
 *       stopped server missed (up to {@code catch-up-max-days}).</li>
 *   <li><b>ARCHIVE_SESSIONS</b>: sessions that ended more than {@code radacct.live-days}
 *       ago move to radacct_hist. Only after SUMMARIES succeeded. Open sessions never move.</li>
 *   <li><b>PURGE_AUDIT</b>: audit trail older than {@code audit.retention-days}, deleted.</li>
 *   <li><b>PURGE_SIGN_IN_RESULTS</b>: RADIUS sign-in results older than
 *       {@code radpostauth.retention-days}, deleted.</li>
 * </ol>
 * Every step is recorded in eod_runs. Each step can be switched off on its own, and the whole
 * batch is off until {@code EOD_ENABLED=true}. When any step fails, one email listing what
 * failed goes to {@code EOD_ALERT_EMAIL} through NotifyHub (EmailSenderService never throws,
 * so a mail problem cannot stop the batch; without NotifyHub it is printed to the log).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EndOfDayJob {

    public static final String STEP_SUMMARIES = "SUMMARIES";
    public static final String STEP_ARCHIVE = "ARCHIVE_SESSIONS";
    public static final String STEP_PURGE_AUDIT = "PURGE_AUDIT";
    public static final String STEP_PURGE_SIGN_IN = "PURGE_SIGN_IN_RESULTS";

    static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");
    private static final String HOLDER = ManagementFactory.getRuntimeMXBean().getName();

    private final TenantRunner tenantRunner;
    private final EodSummaries summaries;
    private final EodHousekeeping housekeeping;
    private final EodRunLog runLog;
    private final EmailSenderService emailSender;
    private final StaffAlertService staffAlerts;

    private final ExecutorService manualRuns = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "eod-manual");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Value("${eod.alert-email:}")
    private String alertEmail;

    @Value("${eod.enabled:false}")
    private boolean enabled;

    @Value("${eod.recompute-days:3}")
    private int recomputeDays;

    @Value("${eod.catch-up-max-days:31}")
    private int catchUpMaxDays;

    @Value("${eod.lease-minutes:180}")
    private int leaseMinutes;

    @Value("${eod.radacct.archive-enabled:true}")
    private boolean archiveEnabled;

    @Value("${eod.radacct.live-days:35}")
    private int liveDays;

    @Value("${eod.audit.purge-enabled:true}")
    private boolean auditPurgeEnabled;

    @Value("${eod.audit.retention-days:3}")
    private int auditRetentionDays;

    @Value("${eod.radpostauth.purge-enabled:true}")
    private boolean signInPurgeEnabled;

    @Value("${eod.radpostauth.retention-days:30}")
    private int signInRetentionDays;

    @Scheduled(cron = "${eod.cron:0 30 1 * * *}", zone = "Africa/Nairobi")
    public void nightly() {
        if (!enabled) {
            return;
        }
        LocalDate yesterday = LocalDate.now(BUSINESS_ZONE).minusDays(1);
        LocalDate from = yesterday.minusDays(Math.max(1, recomputeDays) - 1L);
        LocalDate oldestAllowed = yesterday.minusDays(Math.max(1, catchUpMaxDays) - 1L);
        LocalDate afterLastDone = runLog.lastDone(STEP_SUMMARIES).map(d -> d.plusDays(1)).orElse(from);
        if (afterLastDone.isBefore(from)) {
            from = afterLastDone.isBefore(oldestAllowed) ? oldestAllowed : afterLastDone;
        }
        run(from, yesterday, true, "scheduler");
    }

    /**
     * Starts a run in the background (SYSADMIN, from the API). Housekeeping is optional: a
     * re-run of an old day usually only needs its summaries rebuilt.
     *
     * @return false when a run is already going on
     */
    public boolean startManual(LocalDate from, LocalDate to, boolean housekeepingToo, String by) {
        if (running.get()) {
            return false;
        }
        manualRuns.submit(() -> run(from, to, housekeepingToo, by));
        return true;
    }

    public boolean isRunning() {
        return running.get();
    }

    void run(LocalDate from, LocalDate to, boolean housekeepingToo, String by) {
        if (!running.compareAndSet(false, true)) {
            log.warn("EOD already running in this instance; {}..{} skipped", from, to);
            return;
        }
        List<String> failures = new ArrayList<>();
        try {
            if (!runLog.acquireLease(HOLDER, leaseMinutes)) {
                log.warn("EOD is being run by another instance; {}..{} skipped", from, to);
                return;
            }
            try {
                log.info("EOD start {}..{} by {}", from, to, by);
                boolean summariesOk = buildSummaries(from, to, by, failures);
                if (housekeepingToo) {
                    if (archiveEnabled && summariesOk) {
                        archiveSessions(to, by, failures);
                    } else if (archiveEnabled) {
                        failures.add(STEP_ARCHIVE + ": not run, because the summaries failed (sessions stay in radacct)");
                    }
                    if (auditPurgeEnabled) {
                        purgeAudit(to, by, failures);
                    }
                    if (signInPurgeEnabled) {
                        purgeSignInResults(to, by, failures);
                    }
                }
                log.info("EOD end {}..{}", from, to);
            } finally {
                runLog.releaseLease(HOLDER);
            }
        } catch (RuntimeException ex) {
            failures.add("the run stopped: " + ex.getMessage());
            log.error("EOD {}..{} stopped: {}", from, to, ex.getMessage(), ex);
        } finally {
            running.set(false);
            if (!failures.isEmpty()) {
                alert(from, to, by, failures);
            }
        }
    }

    /**
     * One alert per failed run: to the platform admins (their alert settings apply) and to any
     * extra address in EOD_ALERT_EMAIL. Never throws.
     */
    private void alert(LocalDate from, LocalDate to, String by, List<String> failures) {
        String subject = "IBS end of day FAILED for " + (from.equals(to) ? to : from + " to " + to);
        StringBuilder body = new StringBuilder()
                .append("The IBS end-of-day batch had problems.\n\n")
                .append("Business date(s): ").append(from).append(" to ").append(to).append('\n')
                .append("Started by: ").append(by).append('\n')
                .append("Server: ").append(HOLDER).append("\n\n")
                .append("What failed:\n");
        for (String failure : failures) {
            body.append(" - ").append(failure).append('\n');
        }
        body.append("\nNothing that failed was half-done: a failed summary is rebuilt on the next run, and ")
                .append("sessions are only moved after the summaries succeed.\n")
                .append("Details: GET /api/v1/eod/runs, or table eod_runs. Re-run: POST /api/v1/eod/run?from=&to=\n");
        staffAlerts.raise(new StaffAlert(StaffAlertType.NIGHTLY_BATCH_FAILED, null,
                "eod-failed:" + from + ":" + to + ":" + System.currentTimeMillis(), subject, body.toString(), null, null,
                StaffAlert.Audience.platform()));
        if (alertEmail == null || alertEmail.isBlank()) {
            log.warn("EOD {}..{} had {} failure(s): {}", from, to, failures.size(), failures);
            return;
        }
        for (String to1 : alertEmail.split("[,;]")) {
            if (!to1.isBlank()) {
                emailSender.send(to1.trim(), subject, body.toString(), false);
            }
        }
    }

    /** One eod_runs row per business date; a day is DONE only when every company's summaries were built. */
    private boolean buildSummaries(LocalDate from, LocalDate to, String by, List<String> runFailures) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            days.add(d);
            runLog.started(d, STEP_SUMMARIES, by);
        }
        long[] rows = new long[1];
        List<String> failures = new ArrayList<>();
        tenantRunner.forEachTenant(EodRunLog.ACTOR, company -> {
            try {
                rows[0] += summaries.payments(company, from, to);
                rows[0] += summaries.sessions(company, from, to);
                rows[0] += summaries.routers(company, from, to);
                rows[0] += summaries.ledger(company, from, to);
            } catch (RuntimeException ex) {
                failures.add(name(company) + ": " + ex.getMessage());
                log.error("EOD summaries failed for {}: {}", name(company), ex.getMessage(), ex);
            }
        });
        failures.forEach(f -> runFailures.add(STEP_SUMMARIES + " " + f));
        for (LocalDate d : days) {
            if (failures.isEmpty()) {
                runLog.done(d, STEP_SUMMARIES, d.equals(to) ? rows[0] : 0);
            } else {
                runLog.failed(d, STEP_SUMMARIES, 0, String.join("; ", failures));
            }
        }
        return failures.isEmpty();
    }

    private void archiveSessions(LocalDate day, String by, List<String> failures) {
        LocalDateTime endedBefore = LocalDate.now(BUSINESS_ZONE).minusDays(Math.max(1, liveDays)).atStartOfDay();
        step(day, STEP_ARCHIVE, by, failures, () -> {
            long moved = tenantRunner.callAsPlatform(EodRunLog.ACTOR,
                    () -> housekeeping.archiveEndedSessions(null, endedBefore));
            long[] total = {moved};
            tenantRunner.forEachTenant(EodRunLog.ACTOR,
                    company -> total[0] += housekeeping.archiveEndedSessions(company.getId(), endedBefore));
            return total[0];
        });
    }

    private void purgeAudit(LocalDate day, String by, List<String> failures) {
        LocalDateTime olderThan = LocalDateTime.now(BUSINESS_ZONE).minusDays(Math.max(1, auditRetentionDays));
        step(day, STEP_PURGE_AUDIT, by, failures, () -> {
            long deleted = tenantRunner.callAsPlatform(EodRunLog.ACTOR,
                    () -> housekeeping.purgePlatformAuditLog(olderThan));
            long[] total = {deleted};
            tenantRunner.forEachTenant(EodRunLog.ACTOR,
                    company -> total[0] += housekeeping.purgeAuditLog(company.getId(), olderThan));
            return total[0];
        });
    }

    private void purgeSignInResults(LocalDate day, String by, List<String> failures) {
        LocalDateTime olderThan = LocalDateTime.now(BUSINESS_ZONE).minusDays(Math.max(1, signInRetentionDays));
        step(day, STEP_PURGE_SIGN_IN, by, failures, () -> {
            long deleted = tenantRunner.callAsPlatform(EodRunLog.ACTOR,
                    () -> housekeeping.purgeSignInResults(null, olderThan));
            long[] total = {deleted};
            tenantRunner.forEachTenant(EodRunLog.ACTOR,
                    company -> total[0] += housekeeping.purgeSignInResults(company.getId(), olderThan));
            return total[0];
        });
    }

    private void step(LocalDate day, String step, String by, List<String> failures,
                      java.util.function.LongSupplier work) {
        runLog.started(day, step, by);
        try {
            long rows = work.getAsLong();
            runLog.done(day, step, rows);
            log.info("EOD {} {}: {} rows", day, step, rows);
        } catch (RuntimeException ex) {
            runLog.failed(day, step, 0, ex.getMessage());
            failures.add(step + ": " + ex.getMessage());
            log.error("EOD {} {} failed: {}", day, step, ex.getMessage(), ex);
        }
    }

    private static String name(Company company) {
        return company.getCode() != null ? company.getCode() : String.valueOf(company.getId());
    }

    @PreDestroy
    void stop() {
        manualRuns.shutdownNow();
    }
}
