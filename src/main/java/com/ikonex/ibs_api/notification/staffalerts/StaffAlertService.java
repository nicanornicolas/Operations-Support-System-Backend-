package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.domain.platformfee.PlatformEntity;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Raises alerts to the people who run the system.
 * <p>
 * {@link #raise} never throws and never waits: the alert is handled after the caller's
 * transaction commits (so a rolled-back action alerts nobody), on a thread of its own (so the
 * caller's company binding and database connection are never touched). There the recipients
 * are found, their settings applied, and the alert recorded under its company with one email
 * row per person (sent by {@link StaffAlertDispatcher}) and, for those who get one, a text
 * message in the SMS queue. Raising the same event key twice for a company does nothing the
 * second time.
 * </p>
 */
@Slf4j
@Service
public class StaffAlertService {

    private static final String ACTOR = "staff-alerts";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TenantRunner tenantRunner;
    private final TenantRegistry tenantRegistry;
    private final PlatformEntity platformEntity;
    private final StaffAlertRecipients recipients;
    private final StaffAlertPreferences preferences;
    private final SmsService smsService;
    private final EmailSenderService emailSender;
    private final boolean enabled;
    private final String publicUrl;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "staff-alerts");
        t.setDaemon(true);
        return t;
    });

    public StaffAlertService(JdbcTemplate jdbc, TransactionTemplate tx, TenantRunner tenantRunner,
                             TenantRegistry tenantRegistry, PlatformEntity platformEntity,
                             StaffAlertRecipients recipients, StaffAlertPreferences preferences,
                             SmsService smsService, EmailSenderService emailSender,
                             @Value("${staff-alerts.enabled:${STAFF_ALERTS_ENABLED:true}}") boolean enabled,
                             @Value("${app.public-url:${APP_PUBLIC_URL:https://beesmartbedak.com}}") String publicUrl) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.tenantRunner = tenantRunner;
        this.tenantRegistry = tenantRegistry;
        this.platformEntity = platformEntity;
        this.recipients = recipients;
        this.preferences = preferences;
        this.smsService = smsService;
        this.emailSender = emailSender;
        this.enabled = enabled;
        this.publicUrl = publicUrl == null ? "" : publicUrl.replaceAll("/+$", "");
    }

    /** What happened when an alert was handled. */
    public record Outcome(boolean recorded, int emails, int texts) {
        static final Outcome NOTHING = new Outcome(false, 0, 0);
    }

    /** Raise an alert. Never throws; handled after the current transaction commits. */
    public void raise(StaffAlert alert) {
        if (!enabled || alert == null) {
            return;
        }
        Runnable handOver = () -> {
            try {
                worker.execute(() -> {
                    try {
                        // reads cross companies; each company's writes rebind to that company
                        tenantRunner.callAsPlatform(ACTOR, () -> deliver(alert));
                    } catch (RuntimeException ex) {
                        log.error("[STAFF-ALERT] {} {} could not be raised: {}", alert.type(), alert.eventKey(),
                                ex.getMessage(), ex);
                    }
                });
            } catch (RuntimeException ex) {
                log.error("[STAFF-ALERT] {} {} could not be handed over: {}", alert.type(), alert.eventKey(),
                        ex.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    handOver.run();
                }
            });
        } else {
            handOver.run();
        }
    }

    /**
     * Welcome email to a new staff or investor account: their username and how to set their own
     * password. Nothing is sent when the account has no usable email address.
     */
    public void welcome(Long userIdxno, String username, String firstName, String email, String companyCode,
                        String roleName) {
        if (userIdxno == null || usableEmail(email) == null) {
            return;
        }
        try {
            UUID tenantId = companyCode == null || companyCode.isBlank() ? null : tenantRegistry.getId(companyCode);
            String reset = publicUrl + "/forgot-password?email="
                    + java.net.URLEncoder.encode(email.trim(), java.nio.charset.StandardCharsets.UTF_8);
            String body = "Hello " + (firstName == null || firstName.isBlank() ? username : firstName.trim()) + ",\n\n"
                    + "An account has been created for you on the Beesmart billing system"
                    + (companyCode == null || companyCode.isBlank() ? "" : " (" + companyCode + ")") + ".\n\n"
                    + "Username: " + username + "\n"
                    + (roleName == null ? "" : "Role: " + roleName + "\n") + "\n"
                    + "To choose your own password, open " + reset + " , ask for a code, then enter the code "
                    + "from your email and your new password. If you were given a temporary password, you can "
                    + "sign in with it and change it straight away.\n\n"
                    + "Sign in: " + publicUrl + "/login\n\n"
                    + "If you did not expect this email, ignore it.";
            raise(new StaffAlert(StaffAlertType.ACCOUNT_CREATED, tenantId, "welcome:" + userIdxno,
                    "Your Beesmart account is ready", body, null, null,
                    StaffAlert.Audience.roles(java.util.Set.of()).withUsers(List.of(userIdxno))));
        } catch (RuntimeException ex) {
            log.error("[STAFF-ALERT] welcome email for {} could not be raised: {}", username, ex.getMessage());
        }
    }

    /** Whether an alert with this key was already raised for the company (null = platform). */
    public boolean wasRaised(UUID tenantId, String eventKey) {
        UUID owner = tenantId != null ? tenantId : platformEntity.find().map(PlatformEntity.Ref::id).orElse(null);
        if (owner == null) {
            return false;
        }
        Boolean found = tenantRunner.callAsPlatform(ACTOR, () -> jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM staff_alerts WHERE tenant_id = ? AND event_key = ?)",
                Boolean.class, owner, eventKey));
        return Boolean.TRUE.equals(found);
    }

    /** Handles an alert now, on the calling thread (the worker, or a test). */
    Outcome deliver(StaffAlert alert) {
        UUID owner = alert.tenantId() != null ? alert.tenantId()
                : platformEntity.find().map(PlatformEntity.Ref::id).orElse(null);
        String companyCode = owner == null ? null : tenantRegistry.getCode(owner);
        if (owner != null && wasRaised(owner, alert.eventKey())) {
            return Outcome.NOTHING;
        }
        List<StaffAlertRecipients.Recipient> people = tenantRunner.callAsPlatform(ACTOR,
                () -> recipients.resolve(alert, companyCode));
        Map<String, StaffAlertPreferences.Choice> choices = tenantRunner.callAsPlatform(ACTOR,
                () -> preferences.choices(alert.type(), people));

        Map<String, StaffAlertRecipients.Recipient> emails = new LinkedHashMap<>();
        Map<String, StaffAlertRecipients.Recipient> phones = new LinkedHashMap<>();
        for (StaffAlertRecipients.Recipient person : people) {
            StaffAlertPreferences.Choice choice = choices.get(person.accountType() + ":" + person.accountId());
            if (choice == null) {
                continue;
            }
            String email = usableEmail(person.email());
            if (choice.email() && email != null) {
                emails.putIfAbsent(email.toLowerCase(), person);
            }
            String phone = person.phone() == null ? null : PhoneUtil.toKenyanMobile(person.phone());
            if (choice.sms() && alert.smsText() != null && phone != null && alert.type().offersSms()) {
                phones.putIfAbsent(phone, person);
            }
        }
        String body = fullBody(alert, companyCode);

        if (owner == null) {
            // no platform row to file it under: still tell the platform admins
            log.warn("[STAFF-ALERT] {} {}: no platform company row; emailing {} directly",
                    alert.type(), alert.eventKey(), emails.size());
            emails.keySet().forEach(to -> emailSender.send(to, alert.subject(), body, false));
            return new Outcome(false, emails.size(), 0);
        }

        return tenantRunner.callForTenant(owner, ACTOR, () -> tx.execute(status -> {
            Long alertId = jdbc.query("""
                    INSERT INTO staff_alerts (tenant_id, alert_type, event_key, subject, body)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (tenant_id, event_key) DO NOTHING
                    RETURNING id
                    """, rs -> rs.next() ? rs.getLong(1) : null,
                    owner, alert.type().name(), cut(alert.eventKey(), 200), cut(alert.subject(), 200), body);
            if (alertId == null) {
                return Outcome.NOTHING;
            }
            int queuedEmails = 0;
            for (Map.Entry<String, StaffAlertRecipients.Recipient> one : emails.entrySet()) {
                StaffAlertRecipients.Recipient person = one.getValue();
                queuedEmails += jdbc.update("""
                        INSERT INTO staff_alert_emails (tenant_id, alert_id, account_type, account_id, email, name)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (alert_id, email) DO NOTHING
                        """, owner, alertId, person.accountType(), person.accountId(), one.getKey(),
                        cut(person.name(), 160));
            }
            int queuedTexts = 0;
            for (String phone : phones.keySet()) {
                if (smsService.enqueue(new SmsService.SmsRequest(phone, alert.smsText(), "STAFF_" + alert.type().name(),
                        companyCode, null, "staff:" + alertId + ":" + phone)).isPresent()) {
                    queuedTexts++;
                }
            }
            jdbc.update("UPDATE staff_alerts SET emails = ?, texts = ? WHERE id = ?", queuedEmails, queuedTexts, alertId);
            log.info("[STAFF-ALERT] {} {} ({}): {} email(s), {} text(s) queued", alert.type(), alert.eventKey(),
                    companyCode, queuedEmails, queuedTexts);
            return new Outcome(true, queuedEmails, queuedTexts);
        }));
    }

    String fullBody(StaffAlert alert, String companyCode) {
        List<String> parts = new ArrayList<>();
        parts.add(alert.body().strip());
        if (alert.link() != null && !alert.link().isBlank()) {
            parts.add("Open: " + publicUrl + alert.link());
        }
        if (alert.type() != StaffAlertType.ACCOUNT_CREATED && alert.type() != StaffAlertType.INVESTOR_MESSAGE) {
            parts.add("--\nYou receive this because of your role" + (alert.tenantId() != null && companyCode != null
                    ? " at " + companyCode : "") + ". Choose which alerts you get: " + publicUrl + "/account/alerts");
        }
        return String.join("\n\n", parts);
    }

    public String publicUrl() {
        return publicUrl;
    }

    /** The company's id for its code; null when the code is empty or unknown. */
    public UUID tenantOf(String companyCode) {
        if (companyCode == null || companyCode.isBlank()) {
            return null;
        }
        try {
            return tenantRegistry.getId(companyCode.trim());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    static String usableEmail(String email) {
        if (email == null) {
            return null;
        }
        String trimmed = email.trim();
        return trimmed.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") ? trimmed : null;
    }

    private static String cut(String value, int max) {
        return value == null ? null : value.length() > max ? value.substring(0, max) : value;
    }

    @PreDestroy
    void stop() {
        worker.shutdown();
    }
}
