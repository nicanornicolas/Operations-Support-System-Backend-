package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.common.util.NtHashUtil;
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

    private final JdbcTemplate jdbcTemplate;

    @Value("${radius.acct-interim-interval-seconds:300}")
    private int acctInterimIntervalSeconds = 300;

    public record RadiusUserBatchRequest(
            String username,
            String password,
            String rateLimit,
            LocalDateTime expiryDate,
            String macAddress
    ) {
        public RadiusUserBatchRequest(String username, String password, String rateLimit, LocalDateTime expiryDate) {
            this(username, password, rateLimit, expiryDate, null);
        }
    }

    public void createUser(String username, String password, String rateLimit, LocalDateTime expiryDate) {
        createUsersBatch(List.of(new RadiusUserBatchRequest(username, password, rateLimit, expiryDate)));
    }

    public void updateUserPlan(String username, String rateLimit, LocalDateTime expiryDate) {
        updateUserPlan(username, rateLimit, expiryDate, null);
    }

    public void updateUserPlan(String username, String rateLimit, LocalDateTime expiryDate, String macAddress) {
        String normalizedMac = normalizeNullableMac(macAddress);
        Map<String, List<PasswordRow>> passwordSnapshot = snapshotPasswordRows(targets(username, normalizedMac));
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", username);
        if (normalizedMac != null) {
            jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", normalizedMac);
            jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", normalizedMac);
            jdbcTemplate.update(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)",
                    normalizedMac, username
            );
            jdbcTemplate.update(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'NT-Password', ':=', ?)",
                    normalizedMac, NtHashUtil.ntHash(username)
            );
            log.info("Inserted PPPoE MAC alias dual-password RADIUS rows for {}", normalizedMac);
        }

        for (String target : targets(username, normalizedMac)) {
            if (normalizedMac == null || !target.equals(normalizedMac)) {
                reinsertSnapshotPasswordRows(target, passwordSnapshot);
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
            if (acctInterimIntervalSeconds > 0) {
                jdbcTemplate.update(
                        "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Acct-Interim-Interval', ':=', ?)",
                        target,
                        String.valueOf(acctInterimIntervalSeconds)
                );
            }
        }
    }

    public void disableUser(String username) {
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ? AND attribute = 'Auth-Type'", username);
        jdbcTemplate.update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Auth-Type', ':=', 'Reject')",
                username
        );
    }

    public void enableUser(String username) {
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ? AND attribute = 'Auth-Type'", username);
    }

    public void createUsersBatch(List<RadiusUserBatchRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return;
        }

        Map<String, List<PasswordRow>> passwordSnapshot = new LinkedHashMap<>();
        for (RadiusUserBatchRequest request : requests) {
            String normalizedMac = normalizeNullableMac(request.macAddress());
            // Renew caller doesn't have plaintext so we must resurrect deleted password from snapshot of pre-delete rows.
            if (request.password() == null) {
                passwordSnapshot.putAll(snapshotPasswordRows(targets(request.username(), normalizedMac)));
            }
        }

        List<Object[]> deleteUsernames = requests.stream()
                .map(r -> new Object[]{ r.username() })
                .toList();
        jdbcTemplate.batchUpdate("DELETE FROM radcheck WHERE username = ?", deleteUsernames);
        jdbcTemplate.batchUpdate("DELETE FROM radreply WHERE username = ?", deleteUsernames);

        List<Object[]> passwordInserts = new ArrayList<>();
        List<Object[]> rateLimitInserts = new ArrayList<>();
        List<Object[]> sessionTimeoutInserts = new ArrayList<>();
        List<Object[]> acctInterimInserts = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now(EAT_ZONE);

        for (RadiusUserBatchRequest r : requests) {
            String normalizedMac = normalizeNullableMac(r.macAddress());
            for (String username : targets(r.username(), normalizedMac)) {
                if (r.password() != null && !r.password().isEmpty()) {
                    String plaintextPassword = username.equals(normalizedMac) ? r.username() : r.password();
                    passwordInserts.add(new Object[]{ username, "Cleartext-Password", plaintextPassword });
                    passwordInserts.add(new Object[]{ username, "NT-Password", NtHashUtil.ntHash(plaintextPassword) });
                    log.info("Queued PPPoE dual-password RADIUS rows for {}", username);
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
                if (acctInterimIntervalSeconds > 0) {
                    acctInterimInserts.add(new Object[]{ username, String.valueOf(acctInterimIntervalSeconds) });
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
                              AND attribute IN ('Cleartext-Password', 'NT-Password')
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
