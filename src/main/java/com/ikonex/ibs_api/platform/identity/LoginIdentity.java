package com.ikonex.ibs_api.platform.identity;

import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Finds the one account a person typed at sign-in: their username, email or phone number.
 * <ul>
 *   <li>Usernames and emails match in any letter case.</li>
 *   <li>Phones match in any common spelling (0712..., 712..., 254712..., +254712...), through the
 *       database function app.norm_phone.</li>
 *   <li>Customers (role 05) match by username only: one phone or email may belong to many
 *       customer accounts (one per device), so it cannot name one of them.</li>
 *   <li>Deleted accounts never match.</li>
 *   <li>The database keeps staff, investor and administrator values unique (table
 *       login_identifiers), so a value finds at most one account. If old data still lets a value
 *       match two accounts, it finds none (fail closed) and the person signs in with their
 *       username.</li>
 * </ul>
 * Runs with platform scope: before sign-in nobody is bound to a company yet.
 */
@Component
@RequiredArgsConstructor
public class LoginIdentity {

    public enum Kind { SYSADMIN, USER }

    /**
     * @param username   the stored username (what the sign-in itself uses)
     * @param tenantId   the account's company; null for system administrators and investors
     * @param canSignIn  false for a deactivated account or one not allowed to sign in
     */
    public record Account(Kind kind, String username, UUID tenantId, boolean canSignIn) {
    }

    private static final String SYSADMIN_SQL = """
            SELECT username FROM apiuser
             WHERE lower(username) = lower(?) OR lower(email) = lower(?)
                OR app.norm_phone(phonenumber) = app.norm_phone(CAST(? AS text))
             LIMIT 2""";

    private static final String USER_SQL = """
            SELECT username, tenant_id, (isactive IS NOT FALSE AND can_login IS NOT FALSE) AS can_sign_in FROM users
             WHERE deleted_at IS NULL
               AND (lower(username) = lower(?)
                    OR (role NOT IN ('05', 'CUSTOMER')
                        AND (lower(email) = lower(?)
                             OR app.norm_phone(phone_number) = app.norm_phone(CAST(? AS text)))))
             LIMIT 2""";

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    /** The account for this username, email or phone; empty when there is none (or more than one). */
    public Optional<Account> find(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return Optional.empty();
        }
        String value = identifier.trim();
        String phone = looksLikePhone(value) ? value : null;
        List<Account> found = tenantRunner.callAsPlatform("login-identity", () -> {
            List<Account> accounts = new ArrayList<>(jdbcTemplate.query(SYSADMIN_SQL,
                    (rs, row) -> new Account(Kind.SYSADMIN, rs.getString("username"), null, true),
                    value, value, phone));
            accounts.addAll(jdbcTemplate.query(USER_SQL,
                    (rs, row) -> new Account(Kind.USER, rs.getString("username"),
                            rs.getObject("tenant_id", UUID.class), rs.getBoolean("can_sign_in")),
                    value, value, phone));
            return accounts;
        });
        return found.size() == 1 ? Optional.of(found.get(0)) : Optional.empty();
    }

    /** The stored username for what was typed; what was typed when no single account matches. */
    public String toUsername(String identifier) {
        return find(identifier).map(Account::username).orElse(identifier == null ? null : identifier.trim());
    }

    static boolean looksLikePhone(String value) {
        return value.matches("^\\+?[0-9][0-9 ()-]{6,19}$");
    }
}