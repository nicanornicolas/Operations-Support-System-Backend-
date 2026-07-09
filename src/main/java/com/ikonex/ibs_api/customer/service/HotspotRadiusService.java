package com.ikonex.ibs_api.customer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotRadiusService {

    private static final DateTimeFormatter RADIUS_EXPIRATION_FORMAT =
            DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH);

    private final JdbcTemplate jdbcTemplate;

    public void createHotspotUser(String voucherCode,
                                  String rateLimit,
                                  LocalDateTime expiryDate,
                                  Integer concurrentUserLimit) {
        
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", voucherCode);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", voucherCode);
      
        jdbcTemplate.update("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)", voucherCode, voucherCode);
        int resolvedConcurrentUserLimit = concurrentUserLimit != null && concurrentUserLimit > 0
                ? concurrentUserLimit
                : 1;
        jdbcTemplate.update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'ConcurrentUserLimit', ':=', ?)",
                voucherCode, String.valueOf(resolvedConcurrentUserLimit));
        jdbcTemplate.update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Simultaneous-Use', ':=', ?)",
                voucherCode, String.valueOf(resolvedConcurrentUserLimit));

        if (rateLimit != null && !rateLimit.isBlank()) {
           jdbcTemplate.update("INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)", voucherCode, rateLimit);
        }
      
        if (expiryDate != null) {
            long seconds = Duration.between(LocalDateTime.now(), expiryDate).getSeconds();
            jdbcTemplate.update(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Expiration', ':=', ?)",
                    voucherCode, expiryDate.format(RADIUS_EXPIRATION_FORMAT)
            );

            if (seconds > 0) {
                jdbcTemplate.update(
                        "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Session-Timeout', ':=', ?)",
                        voucherCode, String.valueOf(seconds)
                );
            }
        }
        
        log.info("[Hotspot-Radius] Created RADIUS user for voucher: {}", voucherCode);
    }

    public void deleteHotspotUser(String voucherCode) {
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", voucherCode);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", voucherCode);
        log.info("[Hotspot-Radius] Deleted RADIUS user for voucher: {}", voucherCode);
    }
}
