package com.ikonex.ibs_api.customer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class RadiusUserService {

    private final JdbcTemplate jdbcTemplate;

    public record RadiusUserBatchRequest(
            String username,
            String password,
            String rateLimit,
            LocalDateTime expiryDate
    ) {}

    public void createUser(String username, String password, String rateLimit, LocalDateTime expiryDate) {
        createUsersBatch(List.of(new RadiusUserBatchRequest(username, password, rateLimit, expiryDate)));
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
        LocalDateTime now = LocalDateTime.now();

        for (RadiusUserBatchRequest r : requests) {
            if (r.password() != null) {
                passwordInserts.add(new Object[]{ r.username(), r.password() });
            }
            if (r.rateLimit() != null && !r.rateLimit().isBlank()) {
                rateLimitInserts.add(new Object[]{ r.username(), r.rateLimit() });
            }
            if (r.expiryDate() != null) {
                long seconds = Duration.between(now, r.expiryDate()).getSeconds();
                if (seconds > 0) {
                    sessionTimeoutInserts.add(new Object[]{ r.username(), String.valueOf(seconds) });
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
    }
}