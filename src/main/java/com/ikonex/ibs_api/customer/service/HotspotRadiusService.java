package com.ikonex.ibs_api.customer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotRadiusService {

    private static final DateTimeFormatter RADIUS_EXPIRATION_FORMAT =
            DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH);

    private static final ZoneId RADIUS_ZONE = ZoneId.of("UTC");

    private final JdbcTemplate jdbcTemplate;

    public record HotspotRadiusBatchRequest(
            String voucherCode,
            String rateLimit,
            LocalDateTime expiryDate,
            Integer concurrentUserLimit
    ) {}

    public void createHotspotUser(String voucherCode,
                                  String rateLimit,
                                  LocalDateTime expiryDate,
                                  Integer concurrentUserLimit) {
        createHotspotUsersBatch(List.of(new HotspotRadiusBatchRequest(voucherCode, rateLimit, expiryDate, concurrentUserLimit)));
    }

    public void createHotspotUsersBatch(List<HotspotRadiusBatchRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return;
        }

        List<Object[]> deleteVouchers = requests.stream()
                .map(r -> new Object[]{ r.voucherCode() })
                .toList();
        jdbcTemplate.batchUpdate("DELETE FROM radcheck WHERE username = ?", deleteVouchers);
        jdbcTemplate.batchUpdate("DELETE FROM radreply WHERE username = ?", deleteVouchers);

        List<Object[]> passwordInserts = new ArrayList<>();
        List<Object[]> concurrentLimitInserts = new ArrayList<>();
        List<Object[]> simultaneousUseInserts = new ArrayList<>();
        List<Object[]> rateLimitInserts = new ArrayList<>();
        List<Object[]> expirationInserts = new ArrayList<>();
        List<Object[]> sessionTimeoutInserts = new ArrayList<>();

        Instant now = Instant.now();

        for (HotspotRadiusBatchRequest r : requests) {
            passwordInserts.add(new Object[]{ r.voucherCode(), r.voucherCode() });

            int resolvedLimit = r.concurrentUserLimit() != null && r.concurrentUserLimit() > 0
                    ? r.concurrentUserLimit()
                    : 1;
            String limitStr = String.valueOf(resolvedLimit);
            concurrentLimitInserts.add(new Object[]{ r.voucherCode(), limitStr });
            simultaneousUseInserts.add(new Object[]{ r.voucherCode(), limitStr });

            if (r.rateLimit() != null && !r.rateLimit().isBlank()) {
                rateLimitInserts.add(new Object[]{ r.voucherCode(), r.rateLimit() });
            }

            if (r.expiryDate() != null) {
                // Convert expiryDate (system default timezone) to target RADIUS_ZONE (UTC) for formatting
                String expirationVal = r.expiryDate().atZone(ZoneId.systemDefault())
                        .withZoneSameInstant(RADIUS_ZONE)
                        .format(RADIUS_EXPIRATION_FORMAT);
                expirationInserts.add(new Object[]{ r.voucherCode(), expirationVal });

                Instant expiryInstant = r.expiryDate().atZone(ZoneId.systemDefault()).toInstant();
                long seconds = Duration.between(now, expiryInstant).getSeconds();
                if (seconds > 0) {
                    sessionTimeoutInserts.add(new Object[]{ r.voucherCode(), String.valueOf(seconds) });
                }
            }
        }

        jdbcTemplate.batchUpdate(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)",
                passwordInserts
        );
        jdbcTemplate.batchUpdate(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'ConcurrentUserLimit', ':=', ?)",
                concurrentLimitInserts
        );
        jdbcTemplate.batchUpdate(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Simultaneous-Use', ':=', ?)",
                simultaneousUseInserts
        );

        if (!rateLimitInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)",
                    rateLimitInserts
            );
        }
        if (!expirationInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Expiration', ':=', ?)",
                    expirationInserts
            );
        }
        if (!sessionTimeoutInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Session-Timeout', ':=', ?)",
                    sessionTimeoutInserts
            );
        }

        log.info("[Hotspot-Radius] Created RADIUS users batch of size: {}", requests.size());
    }

    public void deleteHotspotUser(String voucherCode) {
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", voucherCode);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", voucherCode);
        log.info("[Hotspot-Radius] Deleted RADIUS user for voucher: {}", voucherCode);
    }
}
