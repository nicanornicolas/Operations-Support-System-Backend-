package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.notification.service.SmsSendResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Database side of the SMS queue. Each method is its own short transaction, so the provider
 * call in {@link SmsDispatcher} happens with no transaction and no row lock held.
 * Every statement names the company: sms_messages has no row-security policy yet.
 */
@Service
@RequiredArgsConstructor
public class SmsQueueStore {

    private final JdbcTemplate jdbcTemplate;

    public record Claimed(long id, String phone, String content, int attempts) {
    }

    /**
     * Takes up to {@code limit} due messages and marks them SENDING. SKIP LOCKED lets two
     * backend instances share the queue without taking the same row.
     */
    @Transactional
    public List<Claimed> claim(UUID tenantId, int limit) {
        return claim(tenantId, limit, true);
    }

    /**
     * Operational messages (priority 0) always go before promotions (priority 1); promotions are
     * taken only when {@code promotionsAllowed} (inside their sending hours and below their share
     * of the daily limit, see SmsDispatcher).
     */
    @Transactional
    public List<Claimed> claim(UUID tenantId, int limit, boolean promotionsAllowed) {
        return jdbcTemplate.query("""
                UPDATE sms_messages m
                SET status = 'SENDING', attempts = m.attempts + 1, processed_at = now()
                WHERE m.id IN (
                    SELECT q.id FROM sms_messages q
                    WHERE q.tenant_id = ? AND q.status = 'QUEUED' AND q.direction = 'OUTBOUND'
                      AND (q.next_attempt_at IS NULL OR q.next_attempt_at <= now())
                      AND (q.priority = 0 OR ?)
                    ORDER BY q.priority, q.id
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                RETURNING m.id, m.phone_number, m.content, m.attempts
                """, (rs, i) -> new Claimed(rs.getLong("id"), rs.getString("phone_number"),
                        rs.getString("content"), rs.getInt("attempts")),
                tenantId, promotionsAllowed, limit);
    }

    /** Messages handed to the provider for this company since midnight, Nairobi time. */
    public int sentToday(UUID tenantId) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM sms_messages
                WHERE tenant_id = ? AND direction = 'OUTBOUND' AND status IN ('SENT', 'SENDING')
                  AND processed_at >= (date_trunc('day', now() AT TIME ZONE 'Africa/Nairobi') AT TIME ZONE 'Africa/Nairobi')
                """, Integer.class, tenantId);
        return count == null ? 0 : count;
    }

    @Transactional
    public void markSent(long id, SmsSendResult result) {
        jdbcTemplate.update("""
                UPDATE sms_messages
                SET status = 'SENT', processed_at = now(), provider_status = ?, provider_message_id = ?,
                    provider_cost = ?, last_error = NULL, next_attempt_at = NULL
                WHERE id = ? AND status = 'SENDING'
                """, truncate(result.providerStatus(), 60), truncate(result.messageId(), 100),
                truncate(result.cost(), 40), id);
    }

    /** Back to QUEUED for another try after {@code delaySeconds}. */
    @Transactional
    public void markRetry(long id, SmsSendResult result, int delaySeconds) {
        jdbcTemplate.update("""
                UPDATE sms_messages
                SET status = 'QUEUED', processed_at = now(), provider_status = ?, last_error = ?,
                    next_attempt_at = now() + make_interval(secs => ?)
                WHERE id = ? AND status = 'SENDING'
                """, truncate(result.providerStatus(), 60), truncate(result.error(), 500), delaySeconds, id);
    }

    @Transactional
    public void markFailed(long id, SmsSendResult result) {
        jdbcTemplate.update("""
                UPDATE sms_messages
                SET status = 'FAILED', processed_at = now(), provider_status = ?, last_error = ?,
                    next_attempt_at = NULL
                WHERE id = ? AND status = 'SENDING'
                """, truncate(result.providerStatus(), 60), truncate(result.error(), 500), id);
    }

    /**
     * Housekeeping, run before each claim.
     * <ul>
     *   <li>QUEUED for longer than {@code maxAgeMinutes}: EXPIRED. A message about an outage or
     *       a renewal is wrong if it arrives hours late.</li>
     *   <li>SENDING for 10 minutes: the server stopped mid-send. Marked FAILED, not resent:
     *       the provider may already have it, and texting someone twice is worse.</li>
     * </ul>
     *
     * @return number of rows expired
     */
    @Transactional
    public int expireStale(UUID tenantId, int maxAgeMinutes) {
        return expireStale(tenantId, maxAgeMinutes, 72);
    }

    /**
     * As above; promotions (priority 1) are kept {@code promotionMaxAgeHours} instead, because a
     * campaign larger than the day's allowance is sent over several days.
     */
    @Transactional
    public int expireStale(UUID tenantId, int maxAgeMinutes, int promotionMaxAgeHours) {
        jdbcTemplate.update("""
                UPDATE sms_messages
                SET status = 'FAILED', last_error = 'Outcome unknown: the server stopped while sending. Not resent.'
                WHERE tenant_id = ? AND status = 'SENDING' AND processed_at < now() - interval '10 minutes'
                """, tenantId);
        return jdbcTemplate.update("""
                UPDATE sms_messages
                SET status = 'EXPIRED', processed_at = now(),
                    last_error = COALESCE(last_error || ' | ', '') || 'Not sent within ' || ? || ' minutes'
                WHERE tenant_id = ? AND status = 'QUEUED' AND priority = 0 AND sent_at < now() - make_interval(mins => ?)
                """, maxAgeMinutes, tenantId, maxAgeMinutes)
                + jdbcTemplate.update("""
                UPDATE sms_messages
                SET status = 'EXPIRED', processed_at = now(),
                    last_error = COALESCE(last_error || ' | ', '') || 'Promotion not sent within ' || ? || ' hours'
                WHERE tenant_id = ? AND status = 'QUEUED' AND priority > 0 AND sent_at < now() - make_interval(hours => ?)
                """, promotionMaxAgeHours, tenantId, promotionMaxAgeHours);
    }

    private static String truncate(String value, int max) {
        return value == null ? null : (value.length() > max ? value.substring(0, max) : value);
    }
}
