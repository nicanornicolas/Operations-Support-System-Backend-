package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.util.MacUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;

import java.util.ArrayList;
import java.util.List;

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
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", username);
        String normalizedMac = normalizeNullableMac(macAddress);
        if (normalizedMac != null) {
            jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", normalizedMac);
            jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", normalizedMac);
            jdbcTemplate.update(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)",
                    normalizedMac, username
            );
        }

        for (String target : targets(username, normalizedMac)) {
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
                if (r.password() != null) {
                    passwordInserts.add(new Object[]{ username, username.equals(normalizedMac) ? r.username() : r.password() });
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
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)",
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
}
