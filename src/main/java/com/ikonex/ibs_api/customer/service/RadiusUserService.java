package com.ikonex.ibs_api.customer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class RadiusUserService {

    private final JdbcTemplate jdbcTemplate;

    public void createUser(String username, String password, String rateLimit, LocalDateTime expiryDate) {

        // 🔥 CLEAN OLD RECORDS (avoid duplicates)
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", username);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", username);

        // 🔹 1. AUTH (password)
        jdbcTemplate.update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)",
                username, password
        );

        // 🔹 2. SPEED (optional)
        if (rateLimit != null && !rateLimit.isBlank()) {
            jdbcTemplate.update(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)",
                    username, rateLimit
            );
        }

        // 🔥 3. EXPIRY (Session Timeout)
        if (expiryDate != null) {
            long seconds = Duration.between(LocalDateTime.now(), expiryDate).getSeconds();

            if (seconds > 0) {
                jdbcTemplate.update(
                        "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Session-Timeout', ':=', ?)",
                        username, String.valueOf(seconds)
                );
            }
        }
    }
}