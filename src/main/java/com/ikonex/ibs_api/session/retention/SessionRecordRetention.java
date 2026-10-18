package com.ikonex.ibs_api.session.retention;

import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps session records only as long as they are useful (owner decision, 2026-10-08).
 * <ol>
 *   <li><b>Leftover open accounting rows are closed</b> after 24 hours of silence. The router
 *       never sent a Stop (power cut, reboot), so the row would stay "open" for ever, show as a
 *       customer who lost contact, and can block that device's next login. Closing is a status
 *       change: the row and its traffic figures stay.</li>
 *   <li><b>Ended accounting rows are deleted</b> 90 days after they ended.</li>
 *   <li><b>Abandoned purchase attempts are deleted</b> after 30 days: a hotspot session that was
 *       never paid for, never redeemed and belongs to no voucher batch.</li>
 *   <li><b>RADIUS sign-in results</b> (radpostauth, one row per login attempt; owner decision
 *       2026-10-18): rejected attempts are deleted after 24 hours, accepted ones after 30 days,
 *       anything else after 90 days. On 17 Oct the table held 420 158 rows, 89% of a day's
 *       attempts were rejects (devices retrying with expired or wrong credentials), and nothing
 *       deleted them.</li>
 * </ol>
 * Never deleted: a session linked to a payment, a voucher of a batch, or anything redeemed.
 * The Payments page, compensation, reconciliation, investor attribution and outage credits
 * all read those long after the session has ended.
 * <p>
 * Every statement is safe to repeat, so two application instances running this at the same
 * time do no harm. Deletes go in batches so no single statement holds a long lock.
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionRecordRetention {

    private static final String ACTOR = "job:session-record-retention";
    private static final int BATCH = 5_000;
    private static final int MAX_BATCHES = 40;

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    @Value("${session.retention.enabled:true}")
    private boolean enabled;

    @Value("${session.retention.close-silent-after-hours:24}")
    private int closeSilentAfterHours;

    @Value("${session.retention.accounting-days:90}")
    private int accountingDays;

    @Value("${session.retention.abandoned-purchase-days:30}")
    private int abandonedPurchaseDays;

    @Value("${session.retention.sign-in.reject-hours:24}")
    private int signInRejectHours = 24;

    @Value("${session.retention.sign-in.accept-days:30}")
    private int signInAcceptDays = 30;

    @Value("${session.retention.sign-in.other-days:90}")
    private int signInOtherDays = 90;

    @Scheduled(cron = "${session.retention.cron:0 30 3 * * *}", zone = "Africa/Nairobi")
    public void run() {
        if (!enabled) {
            return;
        }
        try {
            // Accounting rows belong to the company of the router that sent them, so each
            // company's rows are handled under that company; platform scope handles only
            // the rows without a company (it may read every row but change none of a
            // company's once radacct is under row security, wave 7 stage 7.3).
            int[] accounting = tenantRunner.callAsPlatform(ACTOR,
                    () -> new int[] {closeSilentAccounting(null), deleteOldAccounting(null)});
            int[] signIns = tenantRunner.callAsPlatform(ACTOR, () -> deleteOldSignInResults(null));
            int[] abandoned = new int[1];
            tenantRunner.forEachTenant(ACTOR, company -> {
                accounting[0] += closeSilentAccounting(company.getId());
                accounting[1] += deleteOldAccounting(company.getId());
                abandoned[0] += deleteAbandonedPurchases(company.getId());
                int[] own = deleteOldSignInResults(company.getId());
                for (int i = 0; i < own.length; i++) signIns[i] += own[i];
            });
            log.info("SESSION_RETENTION closed_silent_accounting={} deleted_old_accounting={} "
                            + "deleted_abandoned_purchases={} deleted_sign_in_rejects={} deleted_sign_in_accepts={} "
                            + "deleted_sign_in_other={}", accounting[0], accounting[1], abandoned[0],
                    signIns[0], signIns[1], signIns[2]);
        } catch (RuntimeException ex) {
            log.error("SESSION_RETENTION failed: {}", ex.getMessage(), ex);
        }
    }

    /**
     * An open row that has not been heard from for {@code close-silent-after-hours} ends at
     * the last moment it was heard from. Rows of a router that is in an outage right now are
     * left alone: its sessions are silent because the router is down, and it may come back.
     */
    int closeSilentAccounting(java.util.UUID tenantId) {
        return jdbcTemplate.update("""
                UPDATE radacct ra
                   SET acctstoptime = COALESCE(ra.acctupdatetime, ra.acctstarttime),
                       acctsessiontime = COALESCE(ra.acctsessiontime, GREATEST(0, CAST(EXTRACT(EPOCH FROM
                           (COALESCE(ra.acctupdatetime, ra.acctstarttime) - ra.acctstarttime)) AS bigint))),
                       acctterminatecause = COALESCE(NULLIF(ra.acctterminatecause, ''), 'Lost-Carrier')
                 WHERE ra.tenant_id IS NOT DISTINCT FROM CAST(? AS uuid)
                   AND ra.acctstoptime IS NULL
                   AND COALESCE(ra.acctupdatetime, ra.acctstarttime) < LOCALTIMESTAMP - MAKE_INTERVAL(hours => ?)
                   AND NOT EXISTS (
                       SELECT 1
                       FROM network_outages o
                       JOIN network_device d ON d.router_id = o.router_idxno
                       WHERE o.status = 'IN_PROGRESS'
                         AND split_part(CAST(ra.nasipaddress AS varchar), '/', 1) IN (d.ip_address, d.vpn_ip))
                """, tenantId, closeSilentAfterHours);
    }

    int deleteOldAccounting(java.util.UUID tenantId) {
        return inBatches("""
                DELETE FROM radacct
                 WHERE radacctid IN (
                       SELECT radacctid FROM radacct
                        WHERE tenant_id IS NOT DISTINCT FROM CAST(? AS uuid)
                          AND acctstoptime IS NOT NULL
                          AND acctstoptime < LOCALTIMESTAMP - MAKE_INTERVAL(days => ?)
                        LIMIT ?)
                """, tenantId, accountingDays, BATCH);
    }

    /**
     * A purchase attempt nobody paid for: no payment, no receipt, no voucher batch, never
     * redeemed, and no payment row that shows money or is still waiting for its outcome.
     */
    int deleteAbandonedPurchases(java.util.UUID tenantId) {
        return inBatches("""
                DELETE FROM hotspot_session
                 WHERE id IN (
                       SELECT hs.id FROM hotspot_session hs
                        WHERE hs.tenant_id = ?
                          AND hs.payment_id IS NULL
                          AND hs.voucher_batch_id IS NULL
                          AND hs.redeemed_at IS NULL
                          AND hs.mpesa_reference IS NULL
                          AND hs.session_status IN ('FAILED', 'PENDING', 'EXPIRED')
                          AND hs.created_at < LOCALTIMESTAMP - MAKE_INTERVAL(days => ?)
                          AND NOT EXISTS (
                              SELECT 1 FROM trigger_payments tp
                               WHERE tp.session_id = hs.id
                                 AND (COALESCE(tp.issuccessfull, FALSE)
                                      OR tp.mpesa_receipt IS NOT NULL
                                      OR COALESCE(tp.status, '') LIKE 'PAID%'
                                      OR COALESCE(tp.status, '') IN ('COMPLETED', 'INITIATING', 'PENDING', 'PENDING_USER_PIN')))
                          AND NOT EXISTS (SELECT 1 FROM hotspot_billing_events e WHERE e.session_id = hs.id)
                        LIMIT ?)
                """, tenantId, abandonedPurchaseDays, BATCH);
    }

    /**
     * RADIUS sign-in results of one company (or, with null, those of no company): rejected after
     * {@code reject-hours}, accepted after {@code accept-days}, any other reply after
     * {@code other-days}. authdate carries its time zone, so it is compared with now().
     *
     * @return rows deleted: rejected, accepted, other
     */
    int[] deleteOldSignInResults(java.util.UUID tenantId) {
        int rejects = inBatches("""
                DELETE FROM radpostauth
                 WHERE id IN (
                       SELECT id FROM radpostauth
                        WHERE tenant_id IS NOT DISTINCT FROM CAST(? AS uuid)
                          AND reply = 'Access-Reject'
                          AND authdate < now() - MAKE_INTERVAL(hours => ?)
                        LIMIT ?)
                """, tenantId, signInRejectHours, BATCH);
        int accepts = inBatches("""
                DELETE FROM radpostauth
                 WHERE id IN (
                       SELECT id FROM radpostauth
                        WHERE tenant_id IS NOT DISTINCT FROM CAST(? AS uuid)
                          AND reply = 'Access-Accept'
                          AND authdate < now() - MAKE_INTERVAL(days => ?)
                        LIMIT ?)
                """, tenantId, signInAcceptDays, BATCH);
        int other = inBatches("""
                DELETE FROM radpostauth
                 WHERE id IN (
                       SELECT id FROM radpostauth
                        WHERE tenant_id IS NOT DISTINCT FROM CAST(? AS uuid)
                          AND reply IS DISTINCT FROM 'Access-Reject'
                          AND reply IS DISTINCT FROM 'Access-Accept'
                          AND authdate < now() - MAKE_INTERVAL(days => ?)
                        LIMIT ?)
                """, tenantId, signInOtherDays, BATCH);
        return new int[] {rejects, accepts, other};
    }

    /** Repeats a "delete up to LIMIT rows" statement until it finds nothing more. */
    private int inBatches(String sql, Object... args) {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            int deleted = jdbcTemplate.update(sql, args);
            total += deleted;
            if (deleted < BATCH) {
                break;
            }
        }
        return total;
    }
}
