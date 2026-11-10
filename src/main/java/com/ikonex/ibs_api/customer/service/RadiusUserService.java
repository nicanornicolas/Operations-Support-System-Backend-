package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.radius.service.RadiusLoginEntries;
import com.ikonex.ibs_api.radius.service.RadiusPasswordHashService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class RadiusUserService {

    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");
    /** FreeRADIUS Expiration format; the times are Nairobi time, as for hotspot logins. */
    private static final java.time.format.DateTimeFormatter RADIUS_EXPIRATION_FORMAT =
            java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", java.util.Locale.ENGLISH);

    private final JdbcTemplate jdbcTemplate;
    private final RadiusPasswordHashService passwordHashService;

    @Value("${radius.acct-interim-interval-seconds:300}")
    private int acctInterimIntervalSeconds = 300;

    /** Acct-Interim-Interval must be positive and within sane bounds. */
    private static final int MIN_ACCT_INTERIM_SECONDS = 60;   // 1 minute
    private static final int MAX_ACCT_INTERIM_SECONDS = 86400; // 24 hours

    public record RadiusUserBatchRequest(
            String username,
            String password,
            String rateLimit,
            LocalDateTime expiryDate,
            String macAddress,
            Integer idleTimeoutSeconds,
            Integer dataCapMb,
            String loginTimeWindow,
            Integer packageAcctInterimSeconds
    ) {
        public RadiusUserBatchRequest(String username, String password, String rateLimit, LocalDateTime expiryDate) {
            this(username, password, rateLimit, expiryDate, null, null, null, null, null);
        }

        public RadiusUserBatchRequest(String username, String password, String rateLimit,
                                      LocalDateTime expiryDate, String macAddress) {
            this(username, password, rateLimit, expiryDate, macAddress, null, null, null, null);
        }
    }

    public void createUser(String username, String password, String rateLimit, LocalDateTime expiryDate) {
        createUsersBatch(List.of(new RadiusUserBatchRequest(username, password, rateLimit, expiryDate)));
    }

    public void updateUserPlan(String username, String rateLimit, LocalDateTime expiryDate) {
        updateUserPlan(username, rateLimit, expiryDate, null, null, null, null, null);
    }

    public void updateUserPlan(String username, String rateLimit, LocalDateTime expiryDate, String macAddress) {
        updateUserPlan(username, rateLimit, expiryDate, macAddress, null, null, null, null);
    }

    public void updateUserPlan(String username,
                               String rateLimit,
                               LocalDateTime expiryDate,
                               String macAddress,
                               Integer idleTimeoutSeconds,
                               Integer dataCapMb,
                               String loginTimeWindow,
                               Integer packageAcctInterimSeconds) {
        String normalizedMac = normalizeNullableMac(macAddress);
        int effectiveAcctInterim = resolveAcctInterim(packageAcctInterimSeconds);
        RadiusLoginEntries.claim(jdbcTemplate, targets(username, normalizedMac));
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", username);
        // The plan's own check rows are rewritten below (one row per attribute is allowed);
        // the password rows and any refusal are kept.
        jdbcTemplate.update(
                "DELETE FROM radcheck WHERE username = ? AND attribute IN ('Max-Octets', 'Login-Time', 'Expiration')", username);
        if (normalizedMac != null) {
            jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", normalizedMac);
            jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", normalizedMac);
            jdbcTemplate.update(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)",
                    normalizedMac, username
            );
            jdbcTemplate.update(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'NT-Password', ':=', ?)",
                    normalizedMac, passwordHashService.generateTripleHashes(username).ntPassword()
            );
            jdbcTemplate.update(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'MD5-Password', ':=', ?)",
                    normalizedMac, passwordHashService.generateTripleHashes(username).md5Password()
            );
            log.info("Inserted PPPoE MAC alias triple-password RADIUS rows for {}", normalizedMac);
        }

        for (String target : targets(username, normalizedMac)) {
            if (expiryDate != null) {
                // FreeRADIUS refuses the login from this moment and ends each session there, even
                // if the expiry jobs do not run; Session-Timeout below is only a fixed duration.
                jdbcTemplate.update(
                        "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Expiration', ':=', ?)",
                        target, expiryDate.format(RADIUS_EXPIRATION_FORMAT));
            }
            if (rateLimit != null && !rateLimit.isBlank()) {
                jdbcTemplate.update(
                        "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)",
                        target,
                        rateLimit
                );
            }
            if (expiryDate != null) {
                long seconds = Duration.between(LocalDateTime.now(EAT_ZONE), expiryDate).getSeconds();
                if (seconds > 0) {
                    jdbcTemplate.update(
                            "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Session-Timeout', ':=', ?)",
                            target,
                            String.valueOf(seconds)
                    );
                }
            }
            if (effectiveAcctInterim > 0) {
                jdbcTemplate.update(
                        "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Acct-Interim-Interval', ':=', ?)",
                        target,
                        String.valueOf(effectiveAcctInterim)
                );
            }
            if (idleTimeoutSeconds != null && idleTimeoutSeconds > 0) {
                jdbcTemplate.update(
                        "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Idle-Timeout', ':=', ?)",
                        target,
                        String.valueOf(idleTimeoutSeconds)
                );
            }
            if (dataCapMb != null && dataCapMb > 0) {
                long bytes = (long) dataCapMb * 1024L * 1024L;
                jdbcTemplate.update(
                        "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Max-Octets', ':=', ?)",
                        target,
                        String.valueOf(bytes)
                );
            }
            if (loginTimeWindow != null && !loginTimeWindow.isBlank()
                    && !loginTimeWindow.equalsIgnoreCase("string")) {
                jdbcTemplate.update(
                        "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Login-Time', ':=', ?)",
                        target,
                        loginTimeWindow.trim()
                );
            }
        }
    }

    public void disableUser(String username) {
        RadiusLoginEntries.claim(jdbcTemplate, List.of(username));
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ? AND attribute = 'Auth-Type'", username);
        jdbcTemplate.update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Auth-Type', ':=', 'Reject')",
                username
        );
    }

    public void enableUser(String username) {
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ? AND attribute = 'Auth-Type'", username);
    }

    /**
     * Replaces only the password entries of a login. Its package settings (speed limit, expiry,
     * caps) and any refusal stay as they are, unlike {@link #createUser}, which rewrites them all.
     */
    public void replacePassword(String username, String password) {
        RadiusLoginEntries.claim(jdbcTemplate, List.of(username));
        var hashes = passwordHashService.generateTripleHashes(password);
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ? AND attribute IN ('Cleartext-Password', 'NT-Password', 'MD5-Password')",
                username);
        jdbcTemplate.batchUpdate("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, ?, ':=', ?)", List.of(
                new Object[]{ username, "Cleartext-Password", password },
                new Object[]{ username, "NT-Password", hashes.ntPassword() },
                new Object[]{ username, "MD5-Password", hashes.md5Password() }));
    }

    /** Moves every RADIUS entry of a login (password, settings, groups) to a new username. */
    public void renameLogin(String fromUsername, String toUsername) {
        RadiusLoginEntries.claim(jdbcTemplate, List.of(fromUsername));
        jdbcTemplate.update("UPDATE radcheck SET username = ? WHERE username = ?", toUsername, fromUsername);
        jdbcTemplate.update("UPDATE radreply SET username = ? WHERE username = ?", toUsername, fromUsername);
        jdbcTemplate.update("UPDATE radusergroup SET username = ? WHERE username = ?", toUsername, fromUsername);
    }

    /** True when a RADIUS login with this name exists, ignoring capitals (visible rows only). */
    public boolean loginExists(String username) {
        Boolean found = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM radcheck WHERE LOWER(username) = LOWER(?))", Boolean.class, username);
        return Boolean.TRUE.equals(found);
    }

    /**
     * The plain-text password RADIUS checks for a login ({@code Cleartext-Password}), or null when
     * the login has none. This is the only readable copy: the application stores a one-way hash.
     */
    public String findCleartextPassword(String username) {
        return jdbcTemplate.query(
                "SELECT value FROM radcheck WHERE username = ? AND attribute = 'Cleartext-Password' ORDER BY id LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null,
                username);
    }

    /** Removes a login from RADIUS: the router refuses it from the next sign-in. */
    public void deleteLogin(String username) {
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", username);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", username);
        jdbcTemplate.update("DELETE FROM radusergroup WHERE username = ?", username);
    }

    public void createUsersBatch(List<RadiusUserBatchRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return;
        }

        // before the snapshot: a renewal reads the password rows it is about to rewrite
        RadiusLoginEntries.claim(jdbcTemplate, requests.stream()
                .flatMap(r -> targets(r.username(), normalizeNullableMac(r.macAddress())).stream())
                .toList());

        Map<String, List<PasswordRow>> passwordSnapshot = new LinkedHashMap<>();
        for (RadiusUserBatchRequest request : requests) {
            String normalizedMac = normalizeNullableMac(request.macAddress());
            // Renew caller doesn't have plaintext so we must resurrect deleted password from snapshot of pre-delete rows.
            if (request.password() == null || request.password().isEmpty()) {
                passwordSnapshot.putAll(snapshotPasswordRows(targets(request.username(), normalizedMac)));
            }
        }

        List<Object[]> deleteUsernames = requests.stream()
                .flatMap(r -> targets(r.username(), normalizeNullableMac(r.macAddress())).stream())
                .distinct()
                .map(username -> new Object[]{ username })
                .toList();
        jdbcTemplate.batchUpdate("DELETE FROM radcheck WHERE username = ?", deleteUsernames);
        jdbcTemplate.batchUpdate("DELETE FROM radreply WHERE username = ?", deleteUsernames);

        List<Object[]> passwordInserts = new ArrayList<>();
        List<Object[]> rateLimitInserts = new ArrayList<>();
        List<Object[]> sessionTimeoutInserts = new ArrayList<>();
        List<Object[]> acctInterimInserts = new ArrayList<>();
        List<Object[]> idleTimeoutInserts = new ArrayList<>();
        List<Object[]> maxOctetsInserts = new ArrayList<>();
        List<Object[]> loginTimeInserts = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now(EAT_ZONE);

        for (RadiusUserBatchRequest r : requests) {
            String normalizedMac = normalizeNullableMac(r.macAddress());
            int effectiveAcctInterim = resolveAcctInterim(r.packageAcctInterimSeconds());
            for (String username : targets(r.username(), normalizedMac)) {
                if (r.password() != null && !r.password().isEmpty()) {
                    String plaintextPassword = username.equals(normalizedMac) ? r.username() : r.password();
                    var tripleHashes = passwordHashService.generateTripleHashes(plaintextPassword);
                    boolean isMacUsername = username.equals(normalizedMac);
                    passwordInserts.add(new Object[]{ username, "Cleartext-Password", plaintextPassword });
                    if (!isMacUsername) {
                        passwordInserts.add(new Object[]{ username, "NT-Password", tripleHashes.ntPassword() });
                        passwordInserts.add(new Object[]{ username, "MD5-Password", tripleHashes.md5Password() });
                    }
                    log.info("Queued PPPoE triple-password RADIUS rows for {}", username);
                } else {
                    List<PasswordRow> existingRows = passwordSnapshot.get(username);
                    if (existingRows != null && !existingRows.isEmpty()) {
                        existingRows.forEach(row -> passwordInserts.add(new Object[]{ username, row.attribute(), row.value() }));
                        log.info("Preserved {} PPPoE password RADIUS rows for {} during passwordless renew", existingRows.size(), username);
                    }
                }
                if (r.rateLimit() != null && !r.rateLimit().isBlank()) {
                    rateLimitInserts.add(new Object[]{ username, r.rateLimit() });
                }
                if (r.expiryDate() != null) {
                    long seconds = Duration.between(now, r.expiryDate()).getSeconds();
                    if (seconds > 0) {
                        sessionTimeoutInserts.add(new Object[]{ username, String.valueOf(seconds) });
                    }
                }
                if (effectiveAcctInterim > 0) {
                    acctInterimInserts.add(new Object[]{ username, String.valueOf(effectiveAcctInterim) });
                }
                if (r.idleTimeoutSeconds() != null && r.idleTimeoutSeconds() > 0) {
                    idleTimeoutInserts.add(new Object[]{ username, String.valueOf(r.idleTimeoutSeconds()) });
                }
                if (r.dataCapMb() != null && r.dataCapMb() > 0) {
                    long bytes = (long) r.dataCapMb() * 1024L * 1024L;
                    maxOctetsInserts.add(new Object[]{ username, String.valueOf(bytes) });
                }
                if (r.loginTimeWindow() != null && !r.loginTimeWindow().isBlank()
                        && !r.loginTimeWindow().equalsIgnoreCase("string")) {
                    loginTimeInserts.add(new Object[]{ username, r.loginTimeWindow().trim() });
                }
            }
        }

        if (!passwordInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, ?, ':=', ?)",
                    passwordInserts
            );
        }
        if (!rateLimitInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)",
                    rateLimitInserts
            );
        }
        if (!sessionTimeoutInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Session-Timeout', ':=', ?)",
                    sessionTimeoutInserts
            );
        }
        if (!acctInterimInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Acct-Interim-Interval', ':=', ?)",
                    acctInterimInserts
            );
        }
        if (!idleTimeoutInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Idle-Timeout', ':=', ?)",
                    idleTimeoutInserts
            );
        }
        if (!maxOctetsInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Max-Octets', ':=', ?)",
                    maxOctetsInserts
            );
        }
        if (!loginTimeInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Login-Time', ':=', ?)",
                    loginTimeInserts
            );
        }
    }

    /**
     * Resolves the effective Acct-Interim-Interval: package-level override wins when
     * non-null and positive, otherwise fall back to the global {@code radius.acct-interim-interval-seconds}.
     */
    private int resolveAcctInterim(Integer packageAcctInterimSeconds) {
        int raw = (packageAcctInterimSeconds != null && packageAcctInterimSeconds > 0)
                ? packageAcctInterimSeconds
                : acctInterimIntervalSeconds;
        return Math.max(MIN_ACCT_INTERIM_SECONDS, Math.min(raw, MAX_ACCT_INTERIM_SECONDS));
    }

    private String normalizeNullableMac(String macAddress) {
        return macAddress == null || macAddress.isBlank() ? null : MacUtils.normalize(macAddress);
    }

    private List<String> targets(String username, String normalizedMac) {
        if (normalizedMac == null || normalizedMac.equals(username)) {
            return List.of(username);
        }
        return List.of(username, normalizedMac);
    }

    private Map<String, List<PasswordRow>> snapshotPasswordRows(List<String> usernames) {
        Map<String, List<PasswordRow>> rowsByUsername = new LinkedHashMap<>();
        for (String username : usernames) {
            List<PasswordRow> rows = jdbcTemplate.query(
                    """
                            SELECT attribute, value
                            FROM radcheck
                            WHERE username = ?
                              AND attribute IN ('Cleartext-Password', 'NT-Password', 'MD5-Password')
                            ORDER BY attribute
                            """,
                    (rs, rowNum) -> new PasswordRow(rs.getString("attribute"), rs.getString("value")),
                    username
            );
            rowsByUsername.put(username, rows);
        }
        return rowsByUsername;
    }

    private void reinsertSnapshotPasswordRows(String username, Map<String, List<PasswordRow>> passwordSnapshot) {
        List<PasswordRow> rows = passwordSnapshot.get(username);
        if (rows == null || rows.isEmpty()) {
            return;
        }
        rows.forEach(row -> jdbcTemplate.update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, ?, ':=', ?)",
                username,
                row.attribute(),
                row.value()
        ));
        log.info("Preserved {} PPPoE password RADIUS rows for {} during plan update", rows.size(), username);
    }

    private record PasswordRow(String attribute, String value) {
    }
}
