package com.ikonex.ibs_api.customer.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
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

    private final JdbcTemplate jdbcTemplate;

    public record HotspotRadiusBatchRequest(
            String voucherCode,
            String phoneNumber,
            String macAddress,
            String rateLimit,
            LocalDateTime expiryDate,
            Integer concurrentUserLimit
    ) {}

    public void createHotspotUser(String voucherCode,
                                  String rateLimit,
                                  LocalDateTime expiryDate,
                                  Integer concurrentUserLimit) {
        createHotspotUserWithPhoneAndMac(voucherCode, null, null, rateLimit, expiryDate, concurrentUserLimit);
    }

    public void createHotspotUserWithPhoneAndMac(String voucherCode,
                                                 String phoneNumber,
                                                 String macAddress,
                                                 String rateLimit,
                                                 LocalDateTime expiryDate,
                                                 Integer concurrentUserLimit) {
        List<HotspotRadiusBatchRequest> requests = new ArrayList<>();
        requests.add(new HotspotRadiusBatchRequest(voucherCode, phoneNumber, macAddress, rateLimit, expiryDate, concurrentUserLimit));
        createHotspotUsersBatch(requests);
    }

    public void createHotspotUsersBatch(List<HotspotRadiusBatchRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return;
        }

        // Collect all usernames (voucher, phone, MAC) for cleanup
        List<Object[]> allUsernames = new ArrayList<>();
        for (HotspotRadiusBatchRequest r : requests) {
            allUsernames.add(new Object[]{ r.voucherCode() });
            if (r.phoneNumber() != null && !r.phoneNumber().isBlank()) {
                allUsernames.add(new Object[]{ normalizePhoneForRadius(r.phoneNumber()) });
            }
            if (r.macAddress() != null && !r.macAddress().isBlank()) {
                allUsernames.add(new Object[]{ normalizeMacForRadius(r.macAddress()) });
            }
        }

        jdbcTemplate.batchUpdate("DELETE FROM radcheck WHERE username = ?", allUsernames);
        jdbcTemplate.batchUpdate("DELETE FROM radreply WHERE username = ?", allUsernames);

        List<Object[]> passwordInserts = new ArrayList<>();
        List<Object[]> concurrentLimitInserts = new ArrayList<>();
        List<Object[]> simultaneousUseInserts = new ArrayList<>();
        List<Object[]> rateLimitInserts = new ArrayList<>();
        List<Object[]> expirationInserts = new ArrayList<>();
        List<Object[]> sessionTimeoutInserts = new ArrayList<>();

        // CRITICAL FIX: Use Africa/Nairobi (EAT, UTC+3) timezone for expiration
        ZonedDateTime nowEAT = ZonedDateTime.now(ZoneId.of("Africa/Nairobi"));

        for (HotspotRadiusBatchRequest r : requests) {
            // 1. Voucher Code entry
            passwordInserts.add(new Object[]{ r.voucherCode(), r.voucherCode() });

            // 2. Phone Number entry (if provided)
            if (r.phoneNumber() != null && !r.phoneNumber().isBlank()) {
                String normalizedPhone = normalizePhoneForRadius(r.phoneNumber());
                passwordInserts.add(new Object[]{ normalizedPhone, normalizedPhone });
                log.info("[Hotspot-Radius] Adding phone login support for: {}", normalizedPhone);
            }

            // 3. MAC Address entry (if provided) - for seamless auto-reconnect
            if (r.macAddress() != null && !r.macAddress().isBlank()) {
                String normalizedMac = normalizeMacForRadius(r.macAddress());
                passwordInserts.add(new Object[]{ normalizedMac, normalizedMac });
                log.info("[Hotspot-Radius] Adding MAC auto-login support for: {}", normalizedMac);
            }

            int resolvedLimit = r.concurrentUserLimit() != null && r.concurrentUserLimit() > 0
                    ? r.concurrentUserLimit()
                    : 1;
            String limitStr = String.valueOf(resolvedLimit);

            // Apply limits to all identifiers
            List<String> identifiers = new ArrayList<>();
            identifiers.add(r.voucherCode());
            if (r.phoneNumber() != null && !r.phoneNumber().isBlank()) {
                identifiers.add(normalizePhoneForRadius(r.phoneNumber()));
            }
            if (r.macAddress() != null && !r.macAddress().isBlank()) {
                identifiers.add(normalizeMacForRadius(r.macAddress()));
            }

            for (String identifier : identifiers) {
                concurrentLimitInserts.add(new Object[]{ identifier, limitStr });
                simultaneousUseInserts.add(new Object[]{ identifier, limitStr });

                if (r.rateLimit() != null && !r.rateLimit().isBlank()) {
                    rateLimitInserts.add(new Object[]{ identifier, r.rateLimit() });
                }

                if (r.expiryDate() != null) {
                    // Format expiration in EAT timezone
                    String expiryEAT = r.expiryDate().atZone(ZoneId.of("Africa/Nairobi")).format(RADIUS_EXPIRATION_FORMAT);
                    expirationInserts.add(new Object[]{ identifier, expiryEAT });
                    
                    // Calculate session timeout in seconds from now (EAT) to expiry
                    long seconds = Duration.between(nowEAT, r.expiryDate().atZone(ZoneId.of("Africa/Nairobi"))).getSeconds();
                    if (seconds > 0) {
                        sessionTimeoutInserts.add(new Object[]{ identifier, String.valueOf(seconds) });
                    }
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

        log.info("[Hotspot-Radius] Created RADIUS users batch of size: {} (with phone/MAC support)", requests.size());
    }

    private String normalizePhoneForRadius(String phone) {
        if (phone == null) return null;
        String clean = phone.trim();
        if (clean.startsWith("+")) clean = clean.substring(1);
        if (clean.startsWith("0")) clean = "254" + clean.substring(1);
        if (!clean.startsWith("254")) clean = "254" + clean;
        return clean;
    }

    private String normalizeMacForRadius(String mac) {
        if (mac == null) return null;
        return mac.trim().toUpperCase();
    }

    public void deleteHotspotUser(String voucherCode) {
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", voucherCode);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", voucherCode);
        log.info("[Hotspot-Radius] Deleted RADIUS user for voucher: {}", voucherCode);
    }

    public void deleteHotspotUserWithPhoneAndMac(String voucherCode, String phoneNumber, String macAddress) {
        List<Object[]> usernames = new ArrayList<>();
        usernames.add(new Object[]{ voucherCode });
        if (phoneNumber != null && !phoneNumber.isBlank()) {
            usernames.add(new Object[]{ normalizePhoneForRadius(phoneNumber) });
        }
        if (macAddress != null && !macAddress.isBlank()) {
            usernames.add(new Object[]{ normalizeMacForRadius(macAddress) });
        }
        jdbcTemplate.batchUpdate("DELETE FROM radcheck WHERE username = ?", usernames);
        jdbcTemplate.batchUpdate("DELETE FROM radreply WHERE username = ?", usernames);
        log.info("[Hotspot-Radius] Deleted RADIUS user for voucher: {} (phone: {}, MAC: {})", voucherCode, phoneNumber, macAddress);
    }

    public void provisionHotspotSubscriber(String phone, String macAddress, String voucher, int durationSeconds, String rateLimit) {
        LocalDateTime expiry = LocalDateTime.now().plusSeconds(durationSeconds);
        createHotspotUserWithPhoneAndMac(voucher, phone, macAddress, rateLimit, expiry, 1);
        log.info("[Hotspot-Radius] Provisioned subscriber — phone: {}, voucher: {}, duration: {}s, rate: {}",
                phone, voucher, durationSeconds, rateLimit);
    }
}
