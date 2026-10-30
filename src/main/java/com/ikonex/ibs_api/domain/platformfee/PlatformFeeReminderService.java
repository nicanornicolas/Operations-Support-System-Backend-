package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlert;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertService;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertType;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * SMS reminders of an unpaid system fee, to whoever pays the agreement: the investor for an
 * investor agreement, the company's admins for the company's own.
 * <ul>
 *   <li>statement issued: once a charge exists, until three days before it is due</li>
 *   <li>three days before the due day</li>
 *   <li>the due day</li>
 *   <li>the day before suspension; the company's admins are told as well when it is an
 *       investor's agreement, because it is their customers who will be turned away</li>
 *   <li>suspended: only while suspension is enforced</li>
 * </ul>
 * Runs each morning. Each reminder goes once per charge and phone: the message queue refuses a
 * second copy of the same key, so a rerun, a restart or a second server sends nothing twice. A
 * run that was missed is caught up by the next one for the reminder then in force; reminders
 * whose day has passed are not sent late. Nothing here changes a standing or blocks a sale.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformFeeReminderService {

    enum Stage { STATEMENT, DUE_SOON, DUE_TODAY, LAST_DAY, SUSPENDED }

    public record RunResult(int agreementsOwing, int remindersQueued, int withoutPhone) { }

    record Owing(UUID agreementId, String agreementCode, String kind, UUID tenantId, String companyCode,
                         String companyName, UUID investorId, String investorName, String investorPhone) { }

    private static final ZoneId EAT = ZoneId.of("Africa/Nairobi");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final String COMPANY_ADMIN_ROLE = com.ikonex.ibs_api.security.Roles.CODE_COMPANY_ADMIN;
    private static final String INVESTOR_ROLE = com.ikonex.ibs_api.security.Roles.CODE_INVESTOR;

    private final JdbcTemplate jdbc;
    private final CompanyWork companyWork;
    private final PlatformFeeService fees;
    private final SmsService smsService;
    private final StaffAlertService staffAlerts;

    @Value("${platform.fees.reminders-enabled:true}")
    private boolean enabled;

    /** The messages only speak of suspension while it really happens. */
    @Value("${platform.fees.suspension-enforced:false}")
    private boolean suspensionEnforced;

    @Scheduled(cron = "${platform.fees.reminders-cron:0 0 8 * * *}", zone = "Africa/Nairobi")
    public void remindDaily() {
        if (!enabled) {
            return;
        }
        try {
            RunResult result = run(LocalDate.now(EAT));
            log.info("PLATFORM_FEE_REMINDERS owing={} queued={} withoutPhone={}", result.agreementsOwing(),
                    result.remindersQueued(), result.withoutPhone());
        } catch (RuntimeException e) {
            log.error("PLATFORM_FEE_REMINDERS failed: {}", e.getMessage(), e);
        }
    }

    public RunResult run(LocalDate today) {
        List<Owing> agreements = companyWork.callUnder(null, "job:platform-fee-reminders", () -> jdbc.query("""
                SELECT a.id, a.agreement_code, a.kind, a.tenant_id, c.code, c.name, i.id, i.legal_name, i.phone
                  FROM investor_agreements a
                  JOIN companies c ON c.id = a.tenant_id
                  JOIN investors i ON i.id = a.investor_id
                 WHERE EXISTS (SELECT 1 FROM platform_fee_entries e WHERE e.agreement_id = a.id)
                 ORDER BY c.name, a.agreement_code
                """, (rs, n) -> new Owing(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6), rs.getObject(7, UUID.class),
                rs.getString(8), rs.getString(9))));
        int owing = 0;
        int queued = 0;
        int withoutPhone = 0;
        for (Owing agreement : agreements) {
            try {
                PlatformFeeService.Standing standing = companyWork.callUnder(null, "job:platform-fee-reminders",
                        () -> fees.standing(agreement.agreementId(), today));
                Stage stage = stage(standing, today, suspensionEnforced);
                if (stage == null) {
                    continue;
                }
                owing++;
                boolean companyPays = "COMPANY".equals(agreement.kind());
                Map<String, String> messages = new LinkedHashMap<>();
                Set<String> payers = companyPays ? adminPhones(agreement.tenantId()) : investorPhones(agreement);
                payers.forEach(phone -> messages.put(phone, message(stage, standing, agreement.agreementCode(),
                        companyPays, suspensionEnforced)));
                if (!companyPays && (stage == Stage.LAST_DAY || stage == Stage.SUSPENDED) && suspensionEnforced) {
                    adminPhones(agreement.tenantId()).forEach(phone -> messages.putIfAbsent(phone,
                            noticeToCompany(stage, standing, agreement.investorName())));
                }
                emailAlerts(stage, standing, agreement, companyPays).forEach(staffAlerts::raise);
                if (payers.isEmpty()) {
                    withoutPhone++;
                    log.warn("PLATFORM_FEE_REMINDERS {} ({}) owes {} but {} has no phone number on record",
                            agreement.agreementCode(), agreement.companyCode(), standing.balance(),
                            companyPays ? "no company admin" : "the investor");
                }
                for (Map.Entry<String, String> one : messages.entrySet()) {
                    // one per charge (its due day), stage and phone
                    String key = "fee:" + agreement.agreementId() + ":" + standing.oldestDueDate() + ":" + stage + ":" + one.getKey();
                    boolean isNew = !alreadyQueued(agreement.tenantId(), key);
                    if (smsService.enqueue(new SmsService.SmsRequest(one.getKey(), one.getValue(),
                            "PLATFORM_FEE_" + stage, agreement.companyCode(), null, key)).isPresent() && isNew) {
                        queued++;
                    }
                }
            } catch (RuntimeException e) {
                log.error("PLATFORM_FEE_REMINDERS failed for {}: {}", agreement.agreementCode(), e.getMessage(), e);
            }
        }
        return new RunResult(owing, queued, withoutPhone);
    }

    /** The reminder in force today for the oldest unpaid charge; null when none is. */
    static Stage stage(PlatformFeeService.Standing standing, LocalDate today, boolean suspensionEnforced) {
        LocalDate due = standing.oldestDueDate();
        LocalDate suspend = standing.suspendDate();
        if (due == null || suspend == null || standing.balance().signum() <= 0) {
            return null;
        }
        if (!today.isBefore(suspend)) {
            return suspensionEnforced ? Stage.SUSPENDED : null;
        }
        if (today.equals(suspend.minusDays(1)) && today.isAfter(due)) {
            return Stage.LAST_DAY;
        }
        if (today.equals(due)) {
            return Stage.DUE_TODAY;
        }
        if (today.isAfter(due)) {
            return null;                       // between the due day and the last day: nothing new to say
        }
        return today.isBefore(due.minusDays(3)) ? Stage.STATEMENT : Stage.DUE_SOON;
    }

    static String message(Stage stage, PlatformFeeService.Standing standing, String agreementCode, boolean companyPays,
                          boolean suspensionEnforced) {
        String amount = "KES " + new DecimalFormat("#,##0.00").format(standing.balance());
        String due = standing.oldestDueDate().format(DAY);
        String suspend = standing.suspendDate().format(DAY);
        String how = companyPays ? " Pay in the system: Finance > Expenses > Pay now."
                : " Pay in the investor portal: Pay now.";
        String stops = "new hotspot purchases and PPPoE renewals on your routers";
        return switch (stage) {
            case STATEMENT -> "System fee statement " + agreementCode + ": " + amount + " is due by " + due + "." + how;
            case DUE_SOON -> "Reminder: system fee " + agreementCode + ", " + amount + ", is due on " + due + "." + how;
            case DUE_TODAY -> "System fee " + agreementCode + ", " + amount + ", is due today."
                    + (suspensionEnforced ? " Unpaid, " + stops + " stop from " + suspend + "." : "") + how;
            case LAST_DAY -> "Final reminder: system fee " + agreementCode + ", " + amount + ", is overdue."
                    + (suspensionEnforced ? " From tomorrow, " + suspend + ", " + stops + " stop until it is paid." : "") + how;
            case SUSPENDED -> "System fee " + agreementCode + ", " + amount + ", is unpaid: " + stops
                    + " are stopped. They resume as soon as it is paid." + how;
        };
    }

    /**
     * The same reminder by email: to whoever pays (the investor's accounts and address, or the
     * company's admins) and, for an investor's agreement, a notice to the company's admins.
     * Once per charge and stage, like the SMS.
     */
    List<StaffAlert> emailAlerts(Stage stage, PlatformFeeService.Standing standing, Owing agreement, boolean companyPays) {
        String key = "fee:" + agreement.agreementId() + ":" + standing.oldestDueDate() + ":" + stage;
        String amount = "KES " + new DecimalFormat("#,##0.00").format(standing.balance());
        String facts = "\n\nAgreement: " + agreement.agreementCode()
                + "\nCompany: " + agreement.companyName() + " (" + agreement.companyCode() + ")"
                + (companyPays ? "" : "\nInvestor: " + agreement.investorName())
                + "\nAmount owing: " + amount
                + "\nDue: " + standing.oldestDueDate().format(DAY)
                + (suspensionEnforced ? "\nNew sales stop on: " + standing.suspendDate().format(DAY) : "");
        String subject = switch (stage) {
            case STATEMENT -> "System fee statement " + agreement.agreementCode() + ": " + amount;
            case DUE_SOON -> "System fee due " + standing.oldestDueDate().format(DAY) + ": " + amount;
            case DUE_TODAY -> "System fee due today: " + amount;
            case LAST_DAY -> "Final reminder: system fee overdue, " + amount;
            case SUSPENDED -> "System fee unpaid: sales stopped";
        };
        StaffAlert toPayer = new StaffAlert(StaffAlertType.FEE_REMINDER, agreement.tenantId(), key, subject,
                message(stage, standing, agreement.agreementCode(), companyPays, suspensionEnforced) + facts,
                companyPays ? "/finance/expenses" : "/finance/investor", null,
                companyPays ? StaffAlert.Audience.roles(Set.of(com.ikonex.ibs_api.security.Roles.COMPANY_ADMIN))
                        : StaffAlert.Audience.roles(Set.of()).withInvestor(agreement.investorId()));
        if (companyPays) {
            return List.of(toPayer);
        }
        String notice = (stage == Stage.LAST_DAY || stage == Stage.SUSPENDED) && suspensionEnforced
                ? noticeToCompany(stage, standing, agreement.investorName())
                : "For your information: the system fee of " + agreement.investorName() + " for the routers they hold "
                + "in your company. The investor pays it; this is the reminder they received.\n\n"
                + message(stage, standing, agreement.agreementCode(), false, suspensionEnforced);
        StaffAlert toCompany = new StaffAlert(StaffAlertType.FEE_REMINDER, agreement.tenantId(), key + ":company",
                subject + " (" + agreement.investorName() + ")", notice + facts, "/finance/investors", null,
                StaffAlert.Audience.roles(Set.of(com.ikonex.ibs_api.security.Roles.COMPANY_ADMIN)));
        return List.of(toPayer, toCompany);
    }

    /** To the company's admins about an investor's agreement: they do not pay it, their customers feel it. */
    static String noticeToCompany(Stage stage, PlatformFeeService.Standing standing, String investorName) {
        String what = "new hotspot purchases and PPPoE renewals on the routers held by " + investorName;
        return stage == Stage.SUSPENDED
                ? "System fee notice: " + what + " are stopped because the investor's system fee is unpaid. "
                + "They resume as soon as the investor pays."
                : "System fee notice: from tomorrow, " + standing.suspendDate().format(DAY) + ", " + what
                + " stop unless the investor pays the system fee today.";
    }

    private Set<String> investorPhones(Owing agreement) {
        Set<String> phones = new LinkedHashSet<>();
        if (agreement.investorPhone() != null) {
            phones.add(agreement.investorPhone());
        }
        phones.addAll(companyWork.callUnder(null, "job:platform-fee-reminders", () -> jdbc.queryForList(
                "SELECT DISTINCT trim(phone_number) FROM users WHERE investor_id = ? AND role = ? AND isactive "
                        + "AND deleted_at IS NULL AND COALESCE(trim(phone_number), '') <> ''",
                String.class, agreement.investorId(), INVESTOR_ROLE)));
        return usable(phones);
    }

    /** One spelling per number (254...), so the same phone typed two ways is reminded once. */
    private static Set<String> usable(java.util.Collection<String> typed) {
        Set<String> phones = new LinkedHashSet<>();
        for (String phone : typed) {
            String mobile = com.ikonex.ibs_api.common.util.PhoneUtil.toKenyanMobile(phone);
            if (mobile != null) {
                phones.add(mobile);
            }
        }
        return phones;
    }

    private Set<String> adminPhones(UUID tenantId) {
        return usable(companyWork.callUnder(null, "job:platform-fee-reminders", () -> jdbc.queryForList(
                "SELECT DISTINCT trim(phone_number) FROM users WHERE tenant_id = ? AND role = ? AND isactive "
                        + "AND deleted_at IS NULL AND COALESCE(trim(phone_number), '') <> ''",
                String.class, tenantId, COMPANY_ADMIN_ROLE)));
    }

    private boolean alreadyQueued(UUID tenantId, String key) {
        Integer found = companyWork.callUnder(null, "job:platform-fee-reminders", () -> jdbc.queryForObject(
                "SELECT count(*) FROM sms_messages WHERE tenant_id = ? AND dedupe_key = ?", Integer.class, tenantId, key));
        return found != null && found > 0;
    }
}
