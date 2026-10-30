package com.ikonex.ibs_api.notification.staffalerts;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Each person's alert switches. Only what a person changed is stored; everything else is the
 * default for their role: email on, a text message where the alert says so.
 */
@Component
@RequiredArgsConstructor
class StaffAlertPreferences {

    record Choice(boolean email, boolean sms) { }

    /** One line of a person's alert settings. */
    record Setting(StaffAlertType type, String label, String description, boolean offersSms, boolean email,
                   boolean sms) { }

    private final JdbcTemplate jdbc;

    static Choice defaults(StaffAlertType type, String roleKey) {
        return new Choice(true, type.smsByDefault(roleKey));
    }

    /** What each of these people chose for {@code type}, by "accountType:accountId". */
    Map<String, Choice> choices(StaffAlertType type, Collection<StaffAlertRecipients.Recipient> recipients) {
        Map<String, Choice> chosen = new HashMap<>();
        for (StaffAlertRecipients.Recipient recipient : recipients) {
            Choice choice = defaults(type, recipient.roleKey());
            if (recipient.hasSettings()) {
                choice = stored(recipient.accountType(), Long.parseLong(recipient.accountId()), type).orElse(choice);
            }
            chosen.put(recipient.accountType() + ":" + recipient.accountId(), choice);
        }
        return chosen;
    }

    List<Setting> settings(String accountType, long accountId, String roleKey) {
        Map<String, Choice> stored = new HashMap<>();
        jdbc.query("SELECT alert_type, email_enabled, sms_enabled FROM staff_alert_preferences "
                        + "WHERE account_type = ? AND account_id = ?",
                rs -> {
                    stored.put(rs.getString(1), new Choice(rs.getBoolean(2), rs.getBoolean(3)));
                }, accountType, accountId);
        return Arrays.stream(StaffAlertType.values())
                .filter(type -> type.switchableFor(roleKey))
                .map(type -> {
                    Choice choice = stored.getOrDefault(type.name(), defaults(type, roleKey));
                    return new Setting(type, type.label(), type.description(), type.offersSms(), choice.email(),
                            type.offersSms() && choice.sms());
                })
                .toList();
    }

    /** Saves the switches for the alerts this person's role has; anything else is ignored. */
    void save(String accountType, long accountId, String roleKey, Map<StaffAlertType, Choice> changes) {
        changes.forEach((type, choice) -> {
            if (!type.switchableFor(roleKey)) {
                return;
            }
            jdbc.update("""
                    INSERT INTO staff_alert_preferences (account_type, account_id, alert_type, email_enabled, sms_enabled)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (account_type, account_id, alert_type)
                    DO UPDATE SET email_enabled = EXCLUDED.email_enabled, sms_enabled = EXCLUDED.sms_enabled,
                                  updated_at = now()
                    """, accountType, accountId, type.name(), choice.email(), type.offersSms() && choice.sms());
        });
    }

    private java.util.Optional<Choice> stored(String accountType, long accountId, StaffAlertType type) {
        return jdbc.query("SELECT email_enabled, sms_enabled FROM staff_alert_preferences "
                        + "WHERE account_type = ? AND account_id = ? AND alert_type = ?",
                rs -> rs.next() ? java.util.Optional.of(new Choice(rs.getBoolean(1), rs.getBoolean(2)))
                        : java.util.Optional.<Choice>empty(), accountType, accountId, type.name());
    }
}
