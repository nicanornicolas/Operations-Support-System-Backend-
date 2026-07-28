package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.util.MacUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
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
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbcTemplate;

    @Value("${radius.acct-interim-interval-seconds:300}")
    private int acctInterimIntervalSeconds = 300;

    public record HotspotRadiusBatchRequest(
            String voucherCode,
            String rateLimit,
            LocalDateTime expiryDate,
            Integer concurrentUserLimit,
            String macAddress,
            String phoneNumber
    ) {
        public HotspotRadiusBatchRequest(
                String voucherCode,
                String rateLimit,
                LocalDateTime expiryDate,
                Integer concurrentUserLimit
        ) {
            this(voucherCode, rateLimit, expiryDate, concurrentUserLimit, null, null);
        }
    }

    public void createHotspotUser(String voucherCode,
                                  String rateLimit,
                                  LocalDateTime expiryDate,
                                  Integer concurrentUserLimit) {
        createHotspotUser(voucherCode, rateLimit, expiryDate, concurrentUserLimit, null, null);
    }

    public void createHotspotUser(String voucherCode,
                                  String rateLimit,
                                  LocalDateTime expiryDate,
                                  Integer concurrentUserLimit,
                                  String macAddress,
                                  String phoneNumber) {
        createHotspotUsersBatch(List.of(new HotspotRadiusBatchRequest(
                voucherCode, rateLimit, expiryDate, concurrentUserLimit, macAddress, phoneNumber)));
    }

    public void createHotspotUsersBatch(List<HotspotRadiusBatchRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return;
        }

        List<String> usernamesToDelete = new ArrayList<>();
        for (HotspotRadiusBatchRequest r : requests) {
            usernamesToDelete.addAll(resolveUsernames(r));
        }

        if (!usernamesToDelete.isEmpty()) {
            List<Object[]> deleteArgs = usernamesToDelete.stream()
                    .map(u -> new Object[]{ u })
                    .toList();
            jdbcTemplate.batchUpdate("DELETE FROM radcheck WHERE username = ?", deleteArgs);
            jdbcTemplate.batchUpdate("DELETE FROM radreply WHERE username = ?", deleteArgs);
        }

        List<Object[]> passwordInserts = new ArrayList<>();
        List<Object[]> concurrentLimitInserts = new ArrayList<>();
        List<Object[]> simultaneousUseInserts = new ArrayList<>();
        List<Object[]> rateLimitInserts = new ArrayList<>();
        List<Object[]> expirationInserts = new ArrayList<>();
        List<Object[]> sessionTimeoutInserts = new ArrayList<>();
        List<Object[]> userNameRewriteInserts = new ArrayList<>();
        List<Object[]> acctInterimInserts = new ArrayList<>();

        Instant now = Instant.now();

        for (HotspotRadiusBatchRequest r : requests) {
            List<String> targetUsernames = resolveUsernames(r);

            int resolvedLimit = r.concurrentUserLimit() != null && r.concurrentUserLimit() > 0
                    ? r.concurrentUserLimit()
                    : 1;
            String limitStr = String.valueOf(resolvedLimit);

            for (String username : targetUsernames) {
                passwordInserts.add(new Object[]{ username, r.voucherCode() });

                concurrentLimitInserts.add(new Object[]{ username, limitStr });
                simultaneousUseInserts.add(new Object[]{ username, limitStr });

                if (r.rateLimit() != null && !r.rateLimit().isBlank()) {
                    rateLimitInserts.add(new Object[]{ username, r.rateLimit() });
                }

                if (r.expiryDate() != null) {
                    String expirationVal = r.expiryDate().atZone(EAT_ZONE)
                            .withZoneSameInstant(RADIUS_ZONE)
                            .format(RADIUS_EXPIRATION_FORMAT);
                    expirationInserts.add(new Object[]{ username, expirationVal });

                    Instant expiryInstant = r.expiryDate().atZone(EAT_ZONE).toInstant();
                    long seconds = Duration.between(now, expiryInstant).getSeconds();
                    if (seconds > 0) {
                        sessionTimeoutInserts.add(new Object[]{ username, String.valueOf(seconds) });
                    }
                }

                if (acctInterimIntervalSeconds > 0) {
                    acctInterimInserts.add(new Object[]{ username, String.valueOf(acctInterimIntervalSeconds) });
                }

                if (!username.equals(r.voucherCode())) {
                    userNameRewriteInserts.add(new Object[]{ username, r.voucherCode() });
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
        if (!userNameRewriteInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'User-Name', '=', ?)",
                    userNameRewriteInserts
            );
        }
        if (!acctInterimInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Acct-Interim-Interval', ':=', ?)",
                    acctInterimInserts
            );
        }

        log.info("[Hotspot-Radius] Created RADIUS users batch of size: {}", requests.size());
    }

    public void deleteHotspotUser(String voucherCode) {
        deleteHotspotUser(voucherCode, null, null);
    }

    public void deleteHotspotUser(String voucherCode, String macAddress, String phoneNumber) {
        List<String> usernames = new ArrayList<>();
        if (voucherCode != null && !voucherCode.isBlank()) usernames.add(voucherCode);
        if (macAddress != null && !macAddress.isBlank()) {
            String normalizedMac = MacUtils.normalize(macAddress);
            if (!normalizedMac.equals(voucherCode)) usernames.add(normalizedMac);
        }
        if (phoneNumber != null && !phoneNumber.isBlank() && !"MANUAL".equalsIgnoreCase(phoneNumber)) usernames.add(phoneNumber);

        if (!usernames.isEmpty()) {
            for (String username : usernames.stream().distinct().toList()) {
                jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", username);
                jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", username);
            }
        }
        log.info("[Hotspot-Radius] Deleted RADIUS users: {}", usernames);
    }

    private List<String> resolveUsernames(HotspotRadiusBatchRequest r) {
        List<String> usernames = new ArrayList<>();
        if (r.voucherCode() == null || r.voucherCode().isBlank()) {
            return usernames;
        }
        usernames.add(r.voucherCode());
        if (r.macAddress() != null && !r.macAddress().isBlank()) {
            String normalizedMac = MacUtils.normalize(r.macAddress());
            if (!normalizedMac.equals(r.voucherCode())) {
                usernames.add(normalizedMac);
            }
        }
        if (r.phoneNumber() != null && !r.phoneNumber().isBlank() && !"MANUAL".equalsIgnoreCase(r.phoneNumber())) {
            usernames.add(r.phoneNumber());
        }
        return usernames.stream().distinct().toList();
    }
}
