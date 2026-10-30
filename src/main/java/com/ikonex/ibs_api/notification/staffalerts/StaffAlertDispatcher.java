package com.ikonex.ibs_api.notification.staffalerts;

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
 * Sends queued alert emails through NotifyHub, one company at a time (the platform's own row
 * included), with the same rules as bulk email: claimed before sending, retried after 1 and 5
 * minutes when the refusal can clear up, FAILED after 3 attempts or a permanent refusal, and
 * FAILED when still queued after {@code staff-alerts.max-queue-age-hours}: an alert that is a
 * day late helps nobody. Alerts older than {@code staff-alerts.retention-days} are deleted.
 */
@Slf4j
@Component
public class StaffAlertDispatcher {

    private static final int[] RETRY_DELAYS_SECONDS = {60, 300};
    private static final int MAX_ATTEMPTS = 3;
    private static final int LEASE_SECONDS = 600;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final NotifyHubClient notifyHub;
    private final SenderIdentityService senderIdentity;
    private final TenantRunner tenantRunner;
    private final int batchSize;
    private final int maxQueueAgeHours;
    private final int retentionDays;

    public StaffAlertDispatcher(JdbcTemplate jdbc, TransactionTemplate tx, NotifyHubClient notifyHub,
                                SenderIdentityService senderIdentity, TenantRunner tenantRunner,
                                @Value("${staff-alerts.batch-size:50}") int batchSize,
                                @Value("${staff-alerts.max-queue-age-hours:24}") int maxQueueAgeHours,
                                @Value("${staff-alerts.retention-days:180}") int retentionDays) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.notifyHub = notifyHub;
        this.senderIdentity = senderIdentity;
        this.tenantRunner = tenantRunner;
        this.batchSize = batchSize;
        this.maxQueueAgeHours = maxQueueAgeHours;
        this.retentionDays = retentionDays;
    }

    record Claimed(long id, long alertId, String alertType, String email, String subject, String body, int attempts) { }

    @Scheduled(fixedDelayString = "${staff-alerts.interval-ms:20000}",
            initialDelayString = "${staff-alerts.initial-delay-ms:45000}")
    public void dispatch() {
        tenantRunner.forEachTenant("job:staff-alert-dispatch", company -> dispatchFor(company.getId(), company.getCode()));
    }

    @Scheduled(cron = "${staff-alerts.cleanup-cron:0 40 3 * * *}", zone = "Africa/Nairobi")
    public void cleanup() {
        tenantRunner.forEachTenant("job:staff-alert-cleanup", company -> {
            int deleted = jdbc.update("DELETE FROM staff_alerts WHERE tenant_id = ? AND created_at < now() - make_interval(days => ?)",
                    company.getId(), retentionDays);
            if (deleted > 0) {
                log.info("[STAFF-ALERT] {}: {} alert(s) older than {} days deleted", company.getCode(), deleted, retentionDays);
            }
        });
    }

    void dispatchFor(UUID tenantId, String companyCode) {
        int expired = jdbc.update("""
                UPDATE staff_alert_emails
                   SET status = 'FAILED', processed_at = now(),
                       last_error = 'Not sent within ' || ? || ' hours of being queued'
                 WHERE tenant_id = ? AND status = 'QUEUED' AND created_at < now() - make_interval(hours => ?)
                """, maxQueueAgeHours, tenantId, maxQueueAgeHours);
        if (expired > 0) {
            log.warn("[STAFF-ALERT] {} alert email(s) for {} expired unsent", expired, companyCode);
        }
        List<Claimed> batch = claim(tenantId);
        if (batch.isEmpty()) {
            return;
        }
        SenderIdentityService.Identity sender = senderIdentity.of(tenantId);
        int sent = 0;
        for (Claimed row : batch) {
            Map<String, Object> metadata = sender.emailReplyTo() == null
                    ? Map.of("staffAlertId", row.alertId(), "alertType", row.alertType())
                    : Map.of("staffAlertId", row.alertId(), "alertType", row.alertType(), "replyTo", sender.emailReplyTo());
            NotifyHubClient.Message message = NotifyHubClient.Message.email(row.email(), row.subject(), row.body(), null)
                    .withCategory(NotifyHubClient.Category.TRANSACTIONAL)
                    .withFrom(sender.emailFrom())
                    .withMetadata(metadata);
            NotifyHubClient.Result result;
            try {
                result = notifyHub.send(message);
            } catch (RuntimeException ex) {
                result = new NotifyHubClient.Result(false, false, "SenderError", null, ex.getClass().getSimpleName());
            }
            if (result.accepted()) {
                sent++;
                jdbc.update("UPDATE staff_alert_emails SET status = 'SENT', provider_message_id = ?, last_error = NULL, "
                        + "processed_at = now() WHERE id = ?", result.id(), row.id());
            } else if (result.retryable() && row.attempts() < MAX_ATTEMPTS) {
                int delay = RETRY_DELAYS_SECONDS[Math.min(row.attempts() - 1, RETRY_DELAYS_SECONDS.length - 1)];
                jdbc.update("UPDATE staff_alert_emails SET next_attempt_at = now() + make_interval(secs => ?), "
                        + "last_error = ? WHERE id = ?", delay, cut(result.status() + ": " + result.error()), row.id());
            } else {
                jdbc.update("UPDATE staff_alert_emails SET status = 'FAILED', last_error = ?, processed_at = now() "
                        + "WHERE id = ?", cut(result.status() + ": " + result.error()), row.id());
            }
        }
        log.info("[STAFF-ALERT] {}: {} of {} alert email(s) handed to NotifyHub", companyCode, sent, batch.size());
    }

    private List<Claimed> claim(UUID tenantId) {
        return tx.execute(status -> jdbc.query("""
                WITH due AS (
                    SELECT e.id FROM staff_alert_emails e
                     WHERE e.tenant_id = ? AND e.status = 'QUEUED' AND e.next_attempt_at <= now()
                     ORDER BY e.id
                     LIMIT ?
                     FOR UPDATE SKIP LOCKED)
                UPDATE staff_alert_emails e
                   SET attempts = e.attempts + 1, next_attempt_at = now() + make_interval(secs => ?)
                  FROM due, staff_alerts a
                 WHERE e.id = due.id AND a.id = e.alert_id
                RETURNING e.id, a.id, a.alert_type, e.email, a.subject, a.body, e.attempts
                """, (rs, n) -> new Claimed(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getInt(7)), tenantId, batchSize, LEASE_SECONDS));
    }

    private static String cut(String value) {
        return value == null ? null : value.length() > 300 ? value.substring(0, 300) : value;
    }
}
