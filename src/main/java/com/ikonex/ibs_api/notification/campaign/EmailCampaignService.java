package com.ikonex.ibs_api.notification.campaign;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bulk email: one campaign per send, one row per recipient. Sending is done by
 * {@link EmailCampaignDispatcher}; this only records what is to be sent.
 * <p>
 * Recipients are named by their account id ({@code users.idxno}, customers and staff alike).
 * Their address is read here, never taken from the request, and only accounts of the
 * sender's own company are accepted. Accounts without an email address are recorded as
 * SKIPPED, so the campaign shows who could not be reached.
 * </p>
 */
@Service
@RequiredArgsConstructor
public class EmailCampaignService {

    public static final int MAX_RECIPIENTS = 2000;
    public static final int MAX_SUBJECT = 200;
    public static final int MAX_BODY = 20_000;

    private final JdbcTemplate jdbc;
    private final CompanyAssignment companyAssignment;
    private final TenantRegistry tenantRegistry;
    private final AuditLogService auditLogService;

    public record Template(String id, String name, String subject, String body) { }

    public record RecipientRef(String recipientType, Long recipientId) { }

    public record SendRequest(List<RecipientRef> recipients, String templateId, String subject, String body,
                              String category) { }

    public record SendResult(boolean queued, long campaignId, int recipients, int skipped) { }

    public record CampaignSummary(long id, String subject, String category, int recipients, int sent, int queued,
                                  int failed, int skipped, String createdBy, OffsetDateTime createdAt) { }

    /** Placeholders: {{customer_name}}, {{first_name}}, {{company_name}}. */
    public static final List<Template> TEMPLATES = List.of(
            new Template("renewal-reminder", "Renewal Reminder", "Your subscription is expiring soon",
                    "Hi {{customer_name}},\n\nYour internet subscription is expiring soon. Renew now to stay "
                            + "connected without interruption.\n\nThank you,\n{{company_name}}"),
            new Template("service-notice", "Service Notice", "Scheduled maintenance notice",
                    "Hi {{customer_name}},\n\nWe will be performing scheduled maintenance that may briefly affect "
                            + "your connection. We apologise for any inconvenience.\n\nThank you,\n{{company_name}}"),
            new Template("general-announcement", "General Announcement", "An update from {{company_name}}",
                    "Hi {{customer_name}},\n\n\n\nThank you,\n{{company_name}}"));

    public List<Template> templates() {
        return TEMPLATES;
    }

    @Transactional
    public SendResult send(SendRequest request) {
        if (request == null || request.recipients() == null || request.recipients().isEmpty()) {
            throw new ApiException("Select at least one recipient.", HttpStatus.BAD_REQUEST);
        }
        if (request.recipients().size() > MAX_RECIPIENTS) {
            throw new ApiException("At most " + MAX_RECIPIENTS + " recipients per send.", HttpStatus.BAD_REQUEST);
        }
        String subject = text(request.subject());
        String body = request.body() == null ? null : request.body().strip();
        if (subject == null || body == null || body.isEmpty()) {
            throw new ApiException("A subject and a message are required.", HttpStatus.BAD_REQUEST);
        }
        if (subject.length() > MAX_SUBJECT || body.length() > MAX_BODY) {
            throw new ApiException("The subject is at most " + MAX_SUBJECT + " characters and the message at most "
                    + MAX_BODY + ".", HttpStatus.BAD_REQUEST);
        }
        String category = "MARKETING".equalsIgnoreCase(text(request.category())) ? "MARKETING" : "TRANSACTIONAL";

        // a SYSADMIN must have a company selected: a campaign goes out under one company
        String companyCode = companyAssignment.resolveForNewRecord(null);
        UUID tenant = tenantRegistry.getId(companyCode);
        String companyName = jdbc.query("SELECT name FROM companies WHERE id = ?",
                rs -> rs.next() ? rs.getString(1) : companyCode, tenant);

        Set<Long> ids = new LinkedHashSet<>();
        Map<Long, String> typeOf = new LinkedHashMap<>();
        for (RecipientRef ref : request.recipients()) {
            if (ref == null || ref.recipientId() == null) {
                continue;
            }
            String type = "SYSTEM_USER".equalsIgnoreCase(ref.recipientType()) ? "SYSTEM_USER" : "CUSTOMER";
            if (ids.add(ref.recipientId())) {
                typeOf.put(ref.recipientId(), type);
            }
        }
        if (ids.isEmpty()) {
            throw new ApiException("Select at least one recipient.", HttpStatus.BAD_REQUEST);
        }
        record Person(long id, String email, String name, String firstName) { }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        List<Object> args = new ArrayList<>(ids);
        args.add(companyCode);
        List<Person> people = jdbc.query("""
                SELECT idxno, NULLIF(btrim(email), ''),
                       COALESCE(NULLIF(btrim(full_name), ''), NULLIF(btrim(fname), ''), username),
                       COALESCE(NULLIF(btrim(fname), ''), NULLIF(btrim(full_name), ''), username)
                  FROM users
                 WHERE idxno IN (%s) AND deleted_at IS NULL AND upper(btrim(company_id)) = upper(?)
                """.formatted(in), (rs, n) -> new Person(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4)), args.toArray());
        if (people.isEmpty()) {
            throw new ApiException("None of the selected people belong to " + companyName + ".", HttpStatus.BAD_REQUEST);
        }

        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO email_campaigns (tenant_id, template_id, subject, body, category, recipients, created_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""", Statement.RETURN_GENERATED_KEYS);
            ps.setObject(1, tenant);
            ps.setString(2, text(request.templateId()));
            ps.setString(3, subject);
            ps.setString(4, body);
            ps.setString(5, category);
            ps.setInt(6, people.size());
            ps.setString(7, SecurityUtils.getCurrentUsername());
            return ps;
        }, key);
        long campaignId = ((Number) key.getKeys().get("id")).longValue();

        int skipped = 0;
        for (Person p : people) {
            boolean reachable = p.email() != null && p.email().contains("@");
            if (!reachable) {
                skipped++;
            }
            jdbc.update("""
                    INSERT INTO email_campaign_recipients (tenant_id, campaign_id, recipient_type, recipient_id, email,
                                                           name, subject, body, status, last_error, processed_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    tenant, campaignId, typeOf.get(p.id()), p.id(), p.email(), p.name(),
                    personalise(subject, p.name(), p.firstName(), companyName),
                    personalise(body, p.name(), p.firstName(), companyName),
                    reachable ? "QUEUED" : "SKIPPED", reachable ? null : "No email address on the account",
                    reachable ? null : OffsetDateTime.now());
        }
        auditLogService.log(SecurityUtils.getCurrentUsername(), "COMMUNICATIONS", "Bulk email", "CREATE",
                "Bulk email \"" + subject + "\" queued for " + (people.size() - skipped) + " recipient(s), "
                        + skipped + " without an email address", "EMAIL_CAMPAIGN", true);
        return new SendResult(true, campaignId, people.size(), skipped);
    }

    /** The company's campaigns, newest first, with how far each has got. */
    public List<CampaignSummary> campaigns() {
        UUID tenant = tenantRegistry.getId(companyAssignment.resolveForNewRecord(null));
        return jdbc.query("""
                SELECT c.id, c.subject, c.category, c.recipients,
                       count(*) FILTER (WHERE r.status = 'SENT')    AS sent,
                       count(*) FILTER (WHERE r.status = 'QUEUED')  AS queued,
                       count(*) FILTER (WHERE r.status = 'FAILED')  AS failed,
                       count(*) FILTER (WHERE r.status = 'SKIPPED') AS skipped,
                       c.created_by, c.created_at
                  FROM email_campaigns c
                  LEFT JOIN email_campaign_recipients r ON r.campaign_id = c.id
                 WHERE c.tenant_id = ?
                 GROUP BY c.id
                 ORDER BY c.created_at DESC
                 LIMIT 100
                """, (rs, n) -> new CampaignSummary(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4),
                rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getString(9),
                rs.getObject(10, OffsetDateTime.class)), tenant);
    }

    static String personalise(String text, String name, String firstName, String companyName) {
        return text.replace("{{customer_name}}", name == null ? "Customer" : name)
                .replace("{{first_name}}", firstName == null ? "there" : firstName)
                .replace("{{company_name}}", companyName == null ? "" : companyName);
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
