package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlert;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertType;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A platform administrator writing to investors (owner request, 2026-11-04): one investor,
 * or every active investor linked to a company. By email (to the investor's active logins and
 * the investor's own address, through the alert email queue) and/or by text (to the same
 * people's phones, through the SMS queue under one company, whose SMS account carries it).
 * Every send is kept in {@code investor_messages}, one row per investor, so both sides can
 * read back what was said.
 *
 * <p>Read and written in platform scope: investors belong to no one company. The caller
 * (SYSADMIN only) is checked by the controller.</p>
 */
@Service
@RequiredArgsConstructor
public class InvestorMessageService {

    public static final int MAX_SUBJECT = 200;
    public static final int MAX_BODY = 5_000;
    public static final int MAX_SMS = 480;

    private static final String ACTIVE_LOGIN = "u.investor_id = ? AND u.role = '04' AND u.deleted_at IS NULL "
            + "AND COALESCE(u.isactive, true) AND COALESCE(u.can_login, true)";

    private final JdbcTemplate jdbc;
    private final CompanyWork companyWork;
    private final TenantRegistry tenantRegistry;
    private final StaffAlertService staffAlerts;
    private final SmsService smsService;
    private final AuditLogService auditLogService;

    /** What to say and how. {@code smsText} empty = the start of {@code body}. */
    public record Message(String subject, String body, String smsText, boolean email, boolean sms) {
    }

    /** One investor's share of a send. */
    public record Delivery(UUID investorId, String investorCode, String investorName, int emails, int texts,
                           String smsCompany, String note) {
    }

    public record SendResult(UUID batchId, List<Delivery> deliveries) {
        public int emails() {
            return deliveries.stream().mapToInt(Delivery::emails).sum();
        }

        public int texts() {
            return deliveries.stream().mapToInt(Delivery::texts).sum();
        }
    }

    public record Sent(long id, UUID batchId, String subject, String body, String smsText, boolean email, boolean sms,
                       int emails, int texts, String smsCompany, String sentBy, OffsetDateTime sentAt) {
    }

    /**
     * @param companyCode the company the texts go under; null = the investor's own company
     *                    (the company of its latest active agreement, else its first link)
     */
    public SendResult sendToInvestor(UUID investorId, String companyCode, Message message) {
        Message m = checked(message);
        return companyWork.callUnder(null, "investor:message", () -> {
            Delivery one = deliver(UUID.randomUUID(), investorId, companyCode, m);
            return new SendResult(null, List.of(one));
        });
    }

    /** Every active investor linked to the company; the texts go under that company. */
    public SendResult sendToCompanyInvestors(String companyCode, Message message) {
        Message m = checked(message);
        if (companyCode == null || companyCode.isBlank()) {
            throw new ApiException("Choose the company whose investors you are writing to.", HttpStatus.BAD_REQUEST);
        }
        UUID tenant = tenantRegistry.getId(companyCode.trim());
        return companyWork.callUnder(null, "investor:message-company", () -> {
            List<UUID> investors = jdbc.query("""
                    SELECT i.id FROM investors i JOIN company_investors ci ON ci.investor_id = i.id
                     WHERE ci.tenant_id = ? AND ci.status = 'ACTIVE' AND i.kind = 'INVESTOR' AND i.status = 'ACTIVE'
                     ORDER BY i.legal_name
                    """, (rs, n) -> rs.getObject(1, UUID.class), tenant);
            if (investors.isEmpty()) {
                throw new ApiException("No active investor is linked to " + companyCode.trim() + ".", HttpStatus.CONFLICT);
            }
            UUID batch = UUID.randomUUID();
            List<Delivery> deliveries = new ArrayList<>();
            for (UUID investor : investors) {
                deliveries.add(deliver(batch, investor, companyCode.trim(), m));
            }
            return new SendResult(batch, deliveries);
        });
    }

    /** What was sent to one investor, newest first. */
    public List<Sent> history(UUID investorId) {
        return companyWork.callUnder(null, "investor:message-history", () -> jdbc.query("""
                SELECT id, batch_id, subject, body, sms_text, send_email, send_sms, emails, texts, company_code,
                       sent_by, created_at
                  FROM investor_messages WHERE investor_id = ? ORDER BY created_at DESC LIMIT 200
                """, (rs, n) -> new Sent(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getBoolean(6), rs.getBoolean(7), rs.getInt(8), rs.getInt(9), rs.getString(10),
                rs.getString(11), rs.getObject(12, OffsetDateTime.class)), investorId));
    }

    private Delivery deliver(UUID batch, UUID investorId, String requestedCompany, Message m) {
        String[] investor = jdbc.query("""
                SELECT code, legal_name, email, phone FROM investors WHERE id = ? AND kind = 'INVESTOR'
                """, rs -> rs.next() ? new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)}
                : null, investorId);
        if (investor == null) {
            throw new ApiException("Investor not found", HttpStatus.NOT_FOUND);
        }
        String company = requestedCompany != null && !requestedCompany.isBlank() ? requestedCompany.trim()
                : homeCompany(investorId);
        UUID tenant = company == null ? null : tenantRegistry.getId(company);

        Set<String> emails = new LinkedHashSet<>();
        Set<String> phones = new LinkedHashSet<>();
        addEmail(emails, investor[2]);
        addPhone(phones, investor[3]);
        jdbc.query("SELECT u.email, u.phone_number FROM users u WHERE " + ACTIVE_LOGIN, rs -> {
            addEmail(emails, rs.getString(1));
            addPhone(phones, rs.getString(2));
        }, investorId);

        int emailCount = m.email() ? emails.size() : 0;
        int textCount = 0;
        List<String> notes = new ArrayList<>();
        if (m.email() && emails.isEmpty()) {
            notes.add("no email address on record");
        }
        if (m.sms() && phones.isEmpty()) {
            notes.add("no phone number on record");
        }
        if (m.sms() && !phones.isEmpty() && company == null) {
            notes.add("no company to send texts under");
        }

        Long id = jdbc.queryForObject("""
                INSERT INTO investor_messages (investor_id, company_code, batch_id, send_email, send_sms, subject, body,
                                               sms_text, emails, sent_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, investorId, company, batch, m.email(), m.sms(), m.subject(), m.body(),
                m.sms() ? m.smsText() : null, emailCount,
                SecurityUtils.getCurrentUsername() == null ? "system" : SecurityUtils.getCurrentUsername());

        if (m.email() && !emails.isEmpty()) {
            // the alert email queue reaches the same people: active logins and the investor's own address
            staffAlerts.raise(new StaffAlert(StaffAlertType.INVESTOR_MESSAGE, tenant, "investor-message:" + id,
                    m.subject(), m.body(), "/finance/investor", null,
                    StaffAlert.Audience.roles(Set.of()).withInvestor(investorId)));
        }
        if (m.sms() && company != null) {
            for (String phone : phones) {
                if (smsService.enqueue(new SmsService.SmsRequest(phone, m.smsText(), "INVESTOR_MESSAGE", company, null,
                        "investor-message:" + id + ":" + phone)).isPresent()) {
                    textCount++;
                }
            }
            jdbc.update("UPDATE investor_messages SET texts = ? WHERE id = ?", textCount, id);
        }
        auditLogService.logPlatform(SecurityUtils.getCurrentUsername(), "Investors", "Messages", "CREATE",
                "Message to investor " + investor[0] + " \"" + m.subject() + "\": " + emailCount + " email(s), "
                        + textCount + " text(s)", "INVESTOR");
        return new Delivery(investorId, investor[0], investor[1], emailCount, textCount, company,
                notes.isEmpty() ? null : String.join("; ", notes));
    }

    /** The company of the investor's latest active agreement, else of its first active link; null when none. */
    private String homeCompany(UUID investorId) {
        return jdbc.query("""
                SELECT c.code FROM investor_agreements a JOIN companies c ON c.id = a.tenant_id
                 WHERE a.investor_id = ? AND a.kind = 'INVESTOR' AND a.status = 'ACTIVE'
                UNION ALL
                SELECT c.code FROM company_investors ci JOIN companies c ON c.id = ci.tenant_id
                 WHERE ci.investor_id = ? AND ci.status = 'ACTIVE'
                LIMIT 1
                """, rs -> rs.next() ? rs.getString(1) : null, investorId, investorId);
    }

    static Message checked(Message m) {
        if (m == null || (!m.email() && !m.sms())) {
            throw new ApiException("Choose email, text message, or both.", HttpStatus.BAD_REQUEST);
        }
        String subject = m.subject() == null ? "" : m.subject().strip();
        String body = m.body() == null ? "" : m.body().strip();
        if (body.isEmpty()) {
            throw new ApiException("Write the message.", HttpStatus.BAD_REQUEST);
        }
        if (m.email() && subject.isEmpty()) {
            throw new ApiException("An email needs a subject.", HttpStatus.BAD_REQUEST);
        }
        if (subject.length() > MAX_SUBJECT || body.length() > MAX_BODY) {
            throw new ApiException("The subject may be " + MAX_SUBJECT + " characters and the message "
                    + MAX_BODY + ".", HttpStatus.BAD_REQUEST);
        }
        String sms = m.smsText() == null || m.smsText().isBlank()
                ? body.replaceAll("\\s+", " ") : m.smsText().strip().replaceAll("\\s+", " ");
        if (m.sms() && sms.length() > MAX_SMS) {
            if (m.smsText() != null && !m.smsText().isBlank()) {
                throw new ApiException("A text message may be " + MAX_SMS + " characters.", HttpStatus.BAD_REQUEST);
            }
            sms = sms.substring(0, MAX_SMS - 3) + "...";
        }
        return new Message(subject.isEmpty() ? null : subject, body, sms, m.email(), m.sms());
    }

    private static void addEmail(Set<String> emails, String email) {
        if (email != null && email.trim().matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            emails.add(email.trim().toLowerCase());
        }
    }

    private static void addPhone(Set<String> phones, String phone) {
        String mobile = phone == null ? null : PhoneUtil.toKenyanMobile(phone);
        if (mobile != null) {
            phones.add(mobile);
        }
    }
}
