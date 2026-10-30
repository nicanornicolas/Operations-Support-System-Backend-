package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.security.Roles;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The signed-in person's own alert settings, and the alerts recently sent in their company.
 * A person only ever reads and changes their own settings: the account comes from the token,
 * never from the request.
 */
@Service
@RequiredArgsConstructor
public class StaffAlertSettingsService {

    private final JdbcTemplate jdbc;
    private final StaffAlertPreferences preferences;

    public record Setting(String type, String label, String description, boolean offersSms, boolean email, boolean sms) { }

    public record MySettings(String email, String phone, List<Setting> alerts) { }

    public record Change(String type, Boolean email, Boolean sms) { }

    public record SentAlert(long id, String type, String label, String subject, int emails, int emailsSent,
                            int emailsFailed, int texts, OffsetDateTime createdAt) { }

    private record Account(String type, long id, String roleKey, String email, String phone) { }

    public MySettings mine() {
        Account me = me();
        return new MySettings(me.email(), me.phone(), preferences.settings(me.type(), me.id(), me.roleKey()).stream()
                .map(s -> new Setting(s.type().name(), s.label(), s.description(), s.offersSms(), s.email(), s.sms()))
                .toList());
    }

    public MySettings saveMine(List<Change> changes) {
        Account me = me();
        Map<StaffAlertType, StaffAlertPreferences.Choice> chosen = new EnumMap<>(StaffAlertType.class);
        Map<String, StaffAlertPreferences.Setting> current = new java.util.HashMap<>();
        preferences.settings(me.type(), me.id(), me.roleKey()).forEach(s -> current.put(s.type().name(), s));
        for (Change change : changes == null ? List.<Change>of() : changes) {
            StaffAlertPreferences.Setting now = change == null ? null : current.get(change.type());
            if (now == null) {
                throw new ApiException("Unknown alert for your role: " + (change == null ? null : change.type()),
                        HttpStatus.BAD_REQUEST);
            }
            chosen.put(now.type(), new StaffAlertPreferences.Choice(
                    change.email() != null ? change.email() : now.email(),
                    change.sms() != null ? change.sms() : now.sms()));
        }
        preferences.save(me.type(), me.id(), me.roleKey(), chosen);
        return mine();
    }

    /** The latest alerts of the caller's company (all companies and the platform for a SYSADMIN without one). */
    public List<SentAlert> recent(int limit) {
        return jdbc.query("""
                SELECT a.id, a.alert_type, a.subject, a.emails, a.texts, a.created_at,
                       count(e.id) FILTER (WHERE e.status = 'SENT') AS sent,
                       count(e.id) FILTER (WHERE e.status = 'FAILED') AS failed
                  FROM staff_alerts a
                  LEFT JOIN staff_alert_emails e ON e.alert_id = a.id
                 WHERE a.alert_type <> 'ACCOUNT_CREATED'
                 GROUP BY a.id
                 ORDER BY a.created_at DESC
                 LIMIT ?
                """, (rs, n) -> {
            String type = rs.getString("alert_type");
            Timestamp at = rs.getTimestamp("created_at");
            return new SentAlert(rs.getLong("id"), type, label(type), rs.getString("subject"), rs.getInt("emails"),
                    rs.getInt("sent"), rs.getInt("failed"), rs.getInt("texts"),
                    at == null ? null : at.toInstant().atOffset(ZoneOffset.ofHours(3)));
        }, Math.max(1, Math.min(limit, 200)));
    }

    private static String label(String type) {
        try {
            return StaffAlertType.valueOf(type).label();
        } catch (IllegalArgumentException ex) {
            return type;
        }
    }

    private Account me() {
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw new ApiException("Not authenticated", HttpStatus.UNAUTHORIZED);
        }
        if (SecurityUtils.isPlatformAdmin(caller)) {
            return jdbc.query("SELECT idxno, email, phonenumber FROM apiuser WHERE username = ?",
                    rs -> rs.next() ? new Account("PLATFORM_ADMIN", rs.getLong(1), Roles.SYSADMIN, rs.getString(2),
                            rs.getString(3)) : null, caller.getUsername());
        }
        Account account = jdbc.query("""
                SELECT u.idxno, %s AS role_key, u.email, u.phone_number FROM users u
                 WHERE u.username = ? AND u.deleted_at IS NULL AND u.role NOT IN ('05', 'CUSTOMER')
                 ORDER BY u.idxno LIMIT 1
                """.formatted(StaffAlertRecipients.ROLE_KEY_SQL),
                rs -> rs.next() ? new Account("USER", rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4))
                        : null, caller.getUsername());
        if (account == null) {
            throw new ApiException("Account not found", HttpStatus.NOT_FOUND);
        }
        return account;
    }
}
