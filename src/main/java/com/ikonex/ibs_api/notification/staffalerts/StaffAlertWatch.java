package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.analytics.service.SmsCreditBalanceCache;
import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import com.ikonex.ibs_api.notification.repository.NotificationProviderRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.Roles;
import com.ikonex.ibs_api.settings.entity.SystemSetting;
import com.ikonex.ibs_api.settings.repository.SystemSettingRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Alerts that come from looking at the state of things rather than from one action:
 * <ul>
 *   <li>router back up: a reported outage that has closed (every 2 minutes)</li>
 *   <li>payment problems: payments that went wrong since the last alert, per company (hourly)</li>
 *   <li>messages not delivered: texts and emails failing or expiring across the platform (hourly,
 *       at most once every 6 hours)</li>
 *   <li>SMS credit low: below the threshold the dashboard uses (hourly, at most once a day)</li>
 * </ul>
 */
@Slf4j
@Component
public class StaffAlertWatch {

    private static final ZoneId EAT = ZoneId.of("Africa/Nairobi");
    /** Same states the operations cockpit counts as unreconciled. */
    static final List<String> PAYMENT_PROBLEMS = List.of("PAID_GL_PENDING", "PAID_PROVISIONING_FAILED", "PAID_TV_MAC_MISSING");
    private static final int LISTED = 20;
    // as the dashboard (OperationsCockpitService) reads it
    private static final String SMS_CHANNEL = "SMS";
    private static final String SMS_PROVIDER = "AFRICASTALKING";
    private static final String BALANCE_LOW_THRESHOLD_KEY = "sms.balance-low-threshold";
    private static final int DEFAULT_BALANCE_THRESHOLD = 100;

    private final JdbcTemplate jdbc;
    private final TenantRunner tenantRunner;
    private final StaffAlertService alerts;
    private final RouterStaffAlerts routerAlerts;
    private final NotificationProviderRepository providers;
    private final EncryptionUtil encryption;
    private final SystemSettingRepository settings;
    private final SmsCreditBalanceCache balances;
    private final boolean smsSendingOn;
    private final int failureThreshold;

    public StaffAlertWatch(JdbcTemplate jdbc, TenantRunner tenantRunner, StaffAlertService alerts,
                           RouterStaffAlerts routerAlerts, NotificationProviderRepository providers,
                           EncryptionUtil encryption, SystemSettingRepository settings, SmsCreditBalanceCache balances,
                           @Value("${sms.enabled:${SMS_ENABLED:false}}") boolean smsSendingOn,
                           @Value("${staff-alerts.messaging-failure-threshold:10}") int failureThreshold) {
        this.jdbc = jdbc;
        this.tenantRunner = tenantRunner;
        this.alerts = alerts;
        this.routerAlerts = routerAlerts;
        this.providers = providers;
        this.encryption = encryption;
        this.settings = settings;
        this.balances = balances;
        this.smsSendingOn = smsSendingOn;
        this.failureThreshold = failureThreshold;
    }

    // ── router back up ───────────────────────────────────────────────────

    @Scheduled(fixedDelayString = "${staff-alerts.restored-interval-ms:120000}", initialDelayString = "${staff-alerts.restored-initial-delay-ms:100000}")
    public void routersBackUp() {
        tenantRunner.forEachTenant("job:staff-alert-restored", company -> {
            List<UUID> closed = jdbc.queryForList("""
                    SELECT o.id FROM network_outages o
                     WHERE lower(o.company_id) = lower(?) AND o.status = 'RESOLVED' AND o.detected_by = 'PROBE'
                       AND o.outage_sms_at IS NOT NULL AND o.closed_by IS NULL
                       AND o.resolved_at > (now() AT TIME ZONE 'Africa/Nairobi') - interval '6 hours'
                    """, UUID.class, company.getCode());
            for (UUID outageId : closed) {
                if (alerts.wasRaised(company.getId(), "router-down:" + outageId)
                        && !alerts.wasRaised(company.getId(), "router-up:" + outageId)) {
                    alerts.raise(routerAlerts.restored(outageId, company.getId()));
                }
            }
        });
    }

    // ── payment problems ─────────────────────────────────────────────────

    @Scheduled(cron = "${staff-alerts.payments-cron:0 5 * * * *}", zone = "Africa/Nairobi")
    public void paymentProblems() {
        tenantRunner.forEachTenant("job:staff-alert-payments", company -> {
            StaffAlert alert = paymentProblems(company.getId(), company.getCode(), LocalDateTime.now(EAT));
            if (alert != null) {
                alerts.raise(alert);
            }
        });
    }

    /** Payments that went wrong since the last such alert (or the last hour); null when none. */
    StaffAlert paymentProblems(UUID tenantId, String companyCode, LocalDateTime now) {
        LocalDateTime since = jdbc.query("""
                SELECT max(created_at) AT TIME ZONE 'Africa/Nairobi' FROM staff_alerts
                 WHERE tenant_id = ? AND alert_type = 'PAYMENT_EXCEPTIONS'
                """, rs -> rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).toLocalDateTime() : null, tenantId);
        if (since == null || since.isBefore(now.minusHours(1))) {
            since = now.minusHours(1);
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT tp.mpesa_receipt, tp.amount, tp.status, tp.provisioning_last_error,
                       COALESCE(tp.updated_at, tp.datecreated) AS at
                  FROM trigger_payments tp
                 WHERE lower(tp.company_id) = lower(?)
                   AND tp.status IN ('PAID_GL_PENDING', 'PAID_PROVISIONING_FAILED', 'PAID_TV_MAC_MISSING')
                   AND COALESCE(tp.updated_at, tp.datecreated) > ?
                   AND tp.datecreated > ? - interval '7 days'
                 ORDER BY COALESCE(tp.updated_at, tp.datecreated)
                """, companyCode, since, now);
        if (rows.isEmpty()) {
            return null;
        }
        StringBuilder body = new StringBuilder()
                .append(rows.size()).append(" payment(s) were received but not finished since ")
                .append(since.toLocalTime().withNano(0)).append(" (Nairobi time):\n\n");
        int shown = 0;
        for (Map<String, Object> row : rows) {
            if (shown++ == LISTED) {
                body.append("... and ").append(rows.size() - LISTED).append(" more.\n");
                break;
            }
            Object amount = row.get("amount");
            body.append(" - ").append(row.get("mpesa_receipt") == null ? "(no receipt)" : row.get("mpesa_receipt"));
            if (amount != null) {
                body.append(", KES ").append(amount instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : amount);
            }
            body.append(": ").append(describe((String) row.get("status")));
            String error = (String) row.get("provisioning_last_error");
            if (error != null && !error.isBlank()) {
                body.append(" (").append(error.length() > 120 ? error.substring(0, 120) : error).append(')');
            }
            body.append('\n');
        }
        body.append("\nThe customer paid. Check each one on the reconciliation screen and finish it or refund it.");
        String hour = now.withMinute(0).withSecond(0).withNano(0).toString();
        return new StaffAlert(StaffAlertType.PAYMENT_EXCEPTIONS, tenantId, "payments:" + hour,
                rows.size() + " payment(s) need attention", body.toString(), "/finance/reconciliation", null,
                StaffAlert.Audience.roles(Set.of(Roles.COMPANY_ADMIN, Roles.FINANCE_MANAGER, Roles.FINANCE_OFFICER)));
    }

    static String describe(String status) {
        return switch (status) {
            case "PAID_PROVISIONING_FAILED" -> "paid, internet not given";
            case "PAID_GL_PENDING" -> "paid, not posted to the ledger";
            case "PAID_TV_MAC_MISSING" -> "paid, TV box not identified";
            default -> status;
        };
    }

    // ── messages not delivered ───────────────────────────────────────────

    @Scheduled(cron = "${staff-alerts.messaging-cron:0 15 * * * *}", zone = "Africa/Nairobi")
    public void messagingFailures() {
        StaffAlert alert = tenantRunner.callAsPlatform("job:staff-alert-messaging",
                () -> messagingFailures(LocalDateTime.now(EAT)));
        if (alert != null) {
            alerts.raise(alert);
        }
    }

    StaffAlert messagingFailures(LocalDateTime now) {
        Map<String, Object> counts = jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM sms_messages WHERE status = 'FAILED' AND processed_at > now() - interval '1 hour') AS sms_failed,
                       (SELECT count(*) FROM sms_messages WHERE status = 'EXPIRED' AND processed_at > now() - interval '1 hour') AS sms_expired,
                       (SELECT count(*) FROM sms_messages WHERE status = 'QUEUED') AS sms_waiting,
                       (SELECT count(*) FROM email_campaign_recipients WHERE status = 'FAILED' AND processed_at > now() - interval '1 hour') AS bulk_failed,
                       (SELECT count(*) FROM staff_alert_emails WHERE status = 'FAILED' AND processed_at > now() - interval '1 hour') AS alerts_failed
                """);
        long smsFailed = number(counts.get("sms_failed"));
        long smsExpired = number(counts.get("sms_expired"));
        long bulkFailed = number(counts.get("bulk_failed"));
        long alertsFailed = number(counts.get("alerts_failed"));
        long total = smsFailed + smsExpired + bulkFailed + alertsFailed;
        if (total < failureThreshold) {
            return null;
        }
        StringBuilder body = new StringBuilder("In the last hour, across all companies:\n\n")
                .append(" - text messages failed: ").append(smsFailed).append('\n')
                .append(" - text messages expired unsent: ").append(smsExpired).append('\n')
                .append(" - bulk emails failed: ").append(bulkFailed).append('\n')
                .append(" - alert emails failed: ").append(alertsFailed).append('\n')
                .append(" - text messages waiting now: ").append(number(counts.get("sms_waiting"))).append("\n\n");
        if (!smsSendingOn) {
            body.append("Text messages are switched off on this server (SMS_ENABLED is not true), so every queued "
                    + "text expires. Set SMS_ENABLED=true in the server .env and restart ibs-api.\n");
        } else {
            body.append("Check NotifyHub (provider, credit, sender ID) and the errors in the sms_messages and "
                    + "email history.\n");
        }
        String block = now.toLocalDate() + "T" + (now.getHour() / 6) * 6;
        return new StaffAlert(StaffAlertType.MESSAGING_FAILURES, null, "messaging:" + block,
                total + " message(s) not delivered in the last hour", body.toString(), "/communications/bulk-email", null,
                StaffAlert.Audience.platform());
    }

    // ── SMS credit low ───────────────────────────────────────────────────

    @Scheduled(cron = "${staff-alerts.sms-credit-cron:0 25 * * * *}", zone = "Africa/Nairobi")
    public void smsCredit() {
        StaffAlert alert = tenantRunner.callAsPlatform("job:staff-alert-sms-credit", () -> smsCredit(LocalDate.now(EAT)));
        if (alert != null) {
            alerts.raise(alert);
        }
    }

    StaffAlert smsCredit(LocalDate today) {
        NotificationProvider provider = providers
                .findFirstByChannelAndProviderNameAndIsActive(SMS_CHANNEL, SMS_PROVIDER, true).orElse(null);
        if (provider == null || provider.getApiSecret() == null) {
            return null;
        }
        Integer balance;
        try {
            balance = balances.balance(provider.getApiKey(), encryption.decrypt(provider.getApiSecret()));
        } catch (RuntimeException ex) {
            log.warn("[STAFF-ALERT] SMS credit could not be read: {}", ex.getMessage());
            return null;
        }
        int threshold = settings.findById(BALANCE_LOW_THRESHOLD_KEY)
                .map(SystemSetting::getValue)
                .filter(v -> v != null && !v.isBlank())
                .map(v -> {
                    try {
                        return Integer.parseInt(v.trim());
                    } catch (NumberFormatException e) {
                        return DEFAULT_BALANCE_THRESHOLD;
                    }
                })
                .orElse(DEFAULT_BALANCE_THRESHOLD);
        if (balance == null || balance >= threshold) {
            return null;
        }
        String body = "The SMS account balance is " + balance + ", below the alert level of " + threshold + ".\n\n"
                + "Top up the SMS account, or texts to customers (receipts, outage notices, reminders) will stop.";
        return new StaffAlert(StaffAlertType.SMS_CREDIT_LOW, null, "sms-credit:" + today,
                "SMS credit low: " + balance, body, "/dashboard", null, StaffAlert.Audience.platform());
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0;
    }
}
