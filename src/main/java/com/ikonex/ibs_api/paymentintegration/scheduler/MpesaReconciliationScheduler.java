package com.ikonex.ibs_api.paymentintegration.scheduler;

import com.ikonex.ibs_api.paymentintegration.service.DarajaReconciliationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

@Slf4j
@Component
@RequiredArgsConstructor
public class MpesaReconciliationScheduler {
    private static final long LOCK_ID = 2026080302L;
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbcTemplate;
    private final DarajaReconciliationService darajaReconciliationService;

    @Scheduled(cron = "0 0 2 * * *", zone = "Africa/Nairobi")
    public void runDailyReconciliation() {
        if (!tryLock()) {
            log.info("[Reconciliation] Skipped because another instance holds the lock");
            return;
        }
        LocalDate yesterday = LocalDate.now(EAT_ZONE).minusDays(1);
        try {
            var summary = darajaReconciliationService.reconcileWindow(yesterday);
            log.info("Reconciliation for date {} — SUMMARY: {}", yesterday, summary);
            if (summary.unmatchedInDaraja() > 0 || summary.ambiguous() > 0) {
                log.warn("Reconciliation flags {} UNMATCHED_IN_DARAJA and {} AMBIGUOUS entries for {}. Audit required.",
                        summary.unmatchedInDaraja(), summary.ambiguous(), yesterday);
            }
        } catch (Exception ex) {
            log.error("RECONCILIATION FAILED FOR YESTERDAY {} - AUDIT IMMEDIATELY", yesterday, ex);
        } finally {
            unlock();
        }
    }

    private boolean tryLock() {
        try {
            Boolean locked = jdbcTemplate.queryForObject("SELECT pg_try_advisory_lock(?)", Boolean.class, LOCK_ID);
            return Boolean.TRUE.equals(locked);
        } catch (Exception ex) {
            log.warn("[Reconciliation] Advisory lock unavailable, running without distributed lock: {}", ex.getMessage());
            return true;
        }
    }

    private void unlock() {
        try {
            jdbcTemplate.queryForObject("SELECT pg_advisory_unlock(?)", Boolean.class, LOCK_ID);
        } catch (Exception ex) {
            log.warn("[Reconciliation] Advisory unlock failed: {}", ex.getMessage());
        }
    }
}
