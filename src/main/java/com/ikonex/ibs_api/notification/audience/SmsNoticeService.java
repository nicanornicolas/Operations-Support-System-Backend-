package com.ikonex.ibs_api.notification.audience;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.notification.promo.PromoText;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * An ordinary SMS to chosen customers ("notice"): a fault at one station, maintenance on one
 * MikroTik, a change of hours. Unlike a promotion it carries no opt-out line, goes out straight
 * away at normal priority and reaches numbers that opted out of promotions.
 * <p>
 * Who receives it is worked out again here from the scope the sender chose: a selected person who
 * is not in that scope of this company is never texted, whatever the request says.
 * </p>
 */
@Service
@RequiredArgsConstructor
public class SmsNoticeService {

    public static final int MAX_CHARACTERS = 612;
    public static final int MAX_RECIPIENTS = 10_000;

    private final JdbcTemplate jdbc;
    private final NetworkAudienceService audience;
    private final ScopedQueryService scope;
    private final TenantRunner tenants;
    private final ObjectMapper json;

    public record SendRequest(AudienceScope scope, List<String> keys, String message) { }

    public record SendResult(long noticeId, int recipients, int smsPerRecipient, int skippedNoPhone) { }

    public record Notice(long id, String message, String audience, int recipients, String createdBy, Instant createdAt,
                         int queued, int sent, int failed, int expired) { }

    public record Company(String code, UUID tenantId) { }

    /** The company a message goes out under; a platform admin must have one selected. */
    public Company company() {
        String code = scope.resolveEffectiveCompanyScope(null);
        if (code == null || code.isBlank()) {
            throw new ApiException("Choose a company first: a message goes out under one company.", HttpStatus.BAD_REQUEST);
        }
        UUID tenantId = tenants.tenantIdOf(code);
        if (tenantId == null) {
            throw new ApiException("Unknown company " + code, HttpStatus.BAD_REQUEST);
        }
        return new Company(code, tenantId);
    }

    @Transactional
    public SendResult send(SendRequest request, String actor) {
        String message = request == null || request.message() == null ? "" : request.message().strip();
        if (message.isEmpty()) {
            throw new ApiException("Write the message first.", HttpStatus.BAD_REQUEST);
        }
        if (message.length() > MAX_CHARACTERS) {
            throw new ApiException("An SMS is at most " + MAX_CHARACTERS + " characters.", HttpStatus.BAD_REQUEST);
        }
        if (request.keys() == null || request.keys().isEmpty()) {
            throw new ApiException("Select at least one recipient.", HttpStatus.BAD_REQUEST);
        }
        Company c = company();
        AudienceScope chosen = (request.scope() == null ? AudienceScope.everyone() : request.scope()).normalised();
        Set<String> wanted = new LinkedHashSet<>(request.keys());
        Set<String> phones = new LinkedHashSet<>();
        int noPhone = 0;
        for (NetworkAudienceService.Person p : audience.people(c.tenantId(), chosen)) {
            if (!wanted.contains(p.key())) {
                continue;
            }
            if (p.phone() == null) {
                noPhone++;
            } else {
                phones.add(p.phone());
            }
        }
        if (phones.isEmpty()) {
            throw new ApiException("None of the selected people in " + c.code() + " has a mobile number.",
                    HttpStatus.BAD_REQUEST);
        }
        if (phones.size() > MAX_RECIPIENTS) {
            throw new ApiException("At most " + MAX_RECIPIENTS + " numbers per message.", HttpStatus.BAD_REQUEST);
        }
        String name = "Notice: " + (message.length() > 60 ? message.substring(0, 60) + "..." : message);
        Long id = jdbc.queryForObject("""
                INSERT INTO sms_campaigns (tenant_id, company_id, name, message, status, kind, audience, recipients,
                                           created_by, queued_by, queued_at)
                VALUES (?, ?, ?, ?, 'QUEUED', 'NOTICE', CAST(? AS jsonb), ?, ?, ?, now())
                RETURNING id
                """, Long.class, c.tenantId(), c.code(), name, message, toJson(chosen), phones.size(), actor, actor);
        int queued = jdbc.update("""
                INSERT INTO sms_messages (tenant_id, company_id, phone_number, direction, template_code, content, status,
                                          sent_at, attempts, priority, campaign_id, dedupe_key)
                SELECT CAST(? AS uuid), ?, p.phone, 'OUTBOUND', 'NOTICE', ?, 'QUEUED', now(), 0, 0, ?, ? || p.phone
                  FROM unnest(CAST(? AS text[])) AS p(phone)
                ON CONFLICT DO NOTHING
                """, c.tenantId(), c.code(), message, id, "notice:" + id + ":",
                "{" + String.join(",", phones) + "}");
        jdbc.update("UPDATE sms_campaigns SET recipients = ? WHERE id = ?", queued, id);
        return new SendResult(id, queued, PromoText.parts(message), noPhone);
    }

    public List<Notice> notices() {
        Company c = company();
        return jdbc.query("""
                SELECT c.id, c.message, c.audience::text, COALESCE(c.recipients, 0), c.created_by, c.created_at,
                       count(m.id) FILTER (WHERE m.status IN ('QUEUED', 'SENDING')),
                       count(m.id) FILTER (WHERE m.status = 'SENT'),
                       count(m.id) FILTER (WHERE m.status = 'FAILED'),
                       count(m.id) FILTER (WHERE m.status = 'EXPIRED')
                  FROM sms_campaigns c
                  LEFT JOIN sms_messages m ON m.campaign_id = c.id AND m.tenant_id = c.tenant_id
                 WHERE c.tenant_id = ? AND c.kind = 'NOTICE'
                 GROUP BY c.id
                 ORDER BY c.created_at DESC
                 LIMIT 50
                """, (rs, n) -> {
            Timestamp at = rs.getTimestamp(6);
            return new Notice(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getString(5),
                    at == null ? null : at.toInstant(), rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getInt(10));
        }, c.tenantId());
    }

    String toJson(AudienceScope scope) {
        if (scope.isEveryone()) {
            return null;
        }
        try {
            return json.writeValueAsString(scope.normalised());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
