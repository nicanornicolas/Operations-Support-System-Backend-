package com.ikonex.ibs_api.notification.campaign;

import com.ikonex.ibs_api.notification.service.NotifyHubClient;
import com.ikonex.ibs_api.notification.service.SenderIdentityService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sends queued bulk-email rows through NotifyHub, one company at a time, at most
 * {@code email.dispatch.batch-size} per company per run.
 * <ul>
 *   <li>Each row is claimed before it is sent (attempt counted, next attempt pushed out), so a
 *       crash between the two never sends it twice in a row.</li>
 *   <li>A refusal that can clear up (provider down, not configured yet) is retried after 1 and
 *       5 minutes; after 3 attempts, or a permanent refusal, the row is FAILED.</li>
 *   <li>Rows still queued after {@code email.dispatch.max-queue-age-hours} are FAILED, so an
 *       old campaign never goes out days later.</li>
 * </ul>
 * The email goes out under the company's sender settings when set, otherwise NotifyHub's default.
 */
@Slf4j
@Component
public class EmailCampaignDispatcher {

    private static final int[] RETRY_DELAYS_SECONDS = {60, 300};
    private static final int MAX_ATTEMPTS = 3;
    /** A claimed row is not picked up again for this long, even if this run dies. */
    private static final int LEASE_SECONDS = 600;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final NotifyHubClient notifyHub;
    private final SenderIdentityService senderIdentity;
    private final TenantRunner tenantRunner;
    private final int batchSize;
    private final int maxQueueAgeHours;

    public EmailCampaignDispatcher(JdbcTemplate jdbc, TransactionTemplate tx, NotifyHubClient notifyHub,
                                   SenderIdentityService senderIdentity, TenantRunner tenantRunner,
                                   @Value("${email.dispatch.batch-size:50}") int batchSize,
                                   @Value("${email.dispatch.max-queue-age-hours:24}") int maxQueueAgeHours) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.notifyHub = notifyHub;
        this.senderIdentity = senderIdentity;
        this.tenantRunner = tenantRunner;
        this.batchSize = batchSize;
        this.maxQueueAgeHours = maxQueueAgeHours;
    }

    record Claimed(long id, String email, String subject, String body, String category, long campaignId,
                   int attempts) { }

    @Scheduled(fixedDelayString = "${email.dispatch.interval-ms:20000}",
            initialDelayString = "${email.dispatch.initial-delay-ms:40000}")
    public void dispatch() {
        tenantRunner.forEachTenant("job:email-dispatch", company -> dispatchFor(company.getId(), company.getCode()));
    }

    void dispatchFor(UUID tenantId, String companyCode) {
        int expired = jdbc.update("""
                UPDATE email_campaign_recipients
                   SET status = 'FAILED', processed_at = now(),
                       last_error = 'Not sent within ' || ? || ' hours of being queued'
                 WHERE tenant_id = ? AND status = 'QUEUED' AND created_at < now() - make_interval(hours => ?)
                """, maxQueueAgeHours, tenantId, maxQueueAgeHours);
        if (expired > 0) {
            log.warn("[EMAIL] {} bulk email(s) for {} expired unsent", expired, companyCode);
        }
        List<Claimed> batch = claim(tenantId);
        if (batch.isEmpty()) {
            return;
        }
        SenderIdentityService.Identity sender = senderIdentity.of(tenantId);
        int sent = 0;
        for (Claimed row : batch) {
            NotifyHubClient.Message message = NotifyHubClient.Message.email(row.email(), row.subject(), row.body(), null)
                    .withCategory("MARKETING".equals(row.category())
                            ? NotifyHubClient.Category.MARKETING : NotifyHubClient.Category.TRANSACTIONAL)
                    .withFrom(sender.emailFrom())
                    .withMetadata(sender.emailReplyTo() == null
                            ? Map.of("campaignId", row.campaignId())
                            : Map.of("campaignId", row.campaignId(), "replyTo", sender.emailReplyTo()));
            NotifyHubClient.Result result;
            try {
                result = notifyHub.send(message);
            } catch (RuntimeException ex) {
                // the client is meant to report, not throw; if it does, whether it left is unknown
                result = new NotifyHubClient.Result(false, false, "SenderError", null, ex.getClass().getSimpleName());
            }
            if (result.accepted()) {
                sent++;
                jdbc.update("UPDATE email_campaign_recipients SET status = 'SENT', provider_message_id = ?, "
                        + "last_error = NULL, processed_at = now() WHERE id = ?", result.id(), row.id());
            } else if (result.retryable() && row.attempts() < MAX_ATTEMPTS) {
                int delay = RETRY_DELAYS_SECONDS[Math.min(row.attempts() - 1, RETRY_DELAYS_SECONDS.length - 1)];
                jdbc.update("UPDATE email_campaign_recipients SET next_attempt_at = now() + make_interval(secs => ?), "
                        + "last_error = ? WHERE id = ?", delay, cut(result.status() + ": " + result.error()), row.id());
            } else {
                jdbc.update("UPDATE email_campaign_recipients SET status = 'FAILED', last_error = ?, "
                        + "processed_at = now() WHERE id = ?", cut(result.status() + ": " + result.error()), row.id());
            }
        }
        log.info("[EMAIL] {}: {} of {} bulk email(s) handed to NotifyHub", companyCode, sent, batch.size());
    }

    /** Due rows of one company, each marked as attempted before it is sent. */
    private List<Claimed> claim(UUID tenantId) {
        return tx.execute(status -> jdbc.query("""
                WITH due AS (
                    SELECT r.id FROM email_campaign_recipients r
                     WHERE r.tenant_id = ? AND r.status = 'QUEUED' AND r.next_attempt_at <= now()
                     ORDER BY r.id
                     LIMIT ?
                     FOR UPDATE SKIP LOCKED)
                UPDATE email_campaign_recipients r
                   SET attempts = r.attempts + 1, next_attempt_at = now() + make_interval(secs => ?)
                  FROM due, email_campaigns c
                 WHERE r.id = due.id AND c.id = r.campaign_id
                RETURNING r.id, r.email, r.subject, r.body, c.category, r.campaign_id, r.attempts
                """, (rs, n) -> new Claimed(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getLong(6), rs.getInt(7)), tenantId, batchSize, LEASE_SECONDS));
    }

    private static String cut(String value) {
        return value == null ? null : value.length() > 300 ? value.substring(0, 300) : value;
    }
}
