package com.ikonex.ibs_api.customer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotRadiusService {

    private final JdbcTemplate jdbcTemplate;

    public void createHotspotUser(String voucherCode, String rateLimit, LocalDateTime expiryDate) {
        
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", voucherCode);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", voucherCode);
      
        jdbcTemplate.update("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)", voucherCode, voucherCode);

        if (rateLimit != null && !rateLimit.isBlank()) {
           jdbcTemplate.update("INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)", voucherCode, rateLimit);
        }
      
        if (expiryDate != null) {
            long seconds = Duration.between(LocalDateTime.now(), expiryDate).getSeconds();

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
