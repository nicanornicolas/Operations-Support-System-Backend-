package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.common.util.NtHashUtil;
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
            String phoneNumber,
            Integer idleTimeoutSeconds,
            Integer dataCapMb,
            String loginTimeWindow,
            Integer packageAcctInterimSeconds
    ) {
        public HotspotRadiusBatchRequest(
                String voucherCode,
                String rateLimit,
                LocalDateTime expiryDate,
                Integer concurrentUserLimit
        ) {
            this(voucherCode, rateLimit, expiryDate, concurrentUserLimit, null, null, null, null, null, null);
        }

        public HotspotRadiusBatchRequest(
                String voucherCode,
                String rateLimit,
                LocalDateTime expiryDate,
                Integer concurrentUserLimit,
                String macAddress,
                String phoneNumber
        ) {
            this(voucherCode, rateLimit, expiryDate, concurrentUserLimit, macAddress, phoneNumber, null, null, null, null);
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
        List<Object[]> idleTimeoutInserts = new ArrayList<>();
        List<Object[]> maxOctetsInserts = new ArrayList<>();
        List<Object[]> loginTimeInserts = new ArrayList<>();

        Instant now = Instant.now();

        for (HotspotRadiusBatchRequest r : requests) {
            List<String> targetUsernames = resolveUsernames(r);
            int effectiveAcctInterim = resolveAcctInterim(r.packageAcctInterimSeconds());

            int resolvedLimit = r.concurrentUserLimit() != null && r.concurrentUserLimit() > 0
                    ? r.concurrentUserLimit()
                    : 1;
            String limitStr = String.valueOf(resolvedLimit);

            for (String username : targetUsernames) {
                passwordInserts.add(new Object[]{ username, "Cleartext-Password", r.voucherCode() });
                passwordInserts.add(new Object[]{ username, "NT-Password", NtHashUtil.ntHash(r.voucherCode()) });
                passwordInserts.add(new Object[]{ username, "MD5-Password", NtHashUtil.md5Hash(r.voucherCode()) });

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
                if (r.loginTimeWindow() != null && !r.loginTimeWindow().isBlank()) {
                    loginTimeInserts.add(new Object[]{ username, r.loginTimeWindow() });
                }

                if (!username.equals(r.voucherCode())) {
                    userNameRewriteInserts.add(new Object[]{ username, r.voucherCode() });
                }
            }
        }

        jdbcTemplate.batchUpdate(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, ?, ':=', ?)",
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

        log.info("[Hotspot-Radius] Created RADIUS users batch of size: {} with PAP/CHAP/MS-CHAPv2 password forms", requests.size());
    }

    public void deleteHotspotUser(String voucherCode) {
        deleteHotspotUser(voucherCode, null, null);
    }

    public void deleteHotspotUser(String voucherCode, String macAddress, String phoneNumber) {
        List<String> usernames = new ArrayList<>();
        if (voucherCode != null && !voucherCode.isBlank()) usernames.add(voucherCode);
        if (macAddress != null && !macAddress.isBlank()) {
            normalizeMacForDeletion(macAddress).stream()
                    .filter(normalizedMac -> !normalizedMac.equals(voucherCode))
                    .forEach(usernames::add);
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

    private java.util.Optional<String> normalizeMacForDeletion(String macAddress) {
        try {
            return java.util.Optional.of(MacUtils.normalize(macAddress));
        } catch (IllegalArgumentException e) {
            log.warn("[Hotspot-Radius] Skipping invalid MAC during RADIUS user deletion: {}", macAddress);
            return java.util.Optional.empty();
        }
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

    private int resolveAcctInterim(Integer packageAcctInterimSeconds) {
        if (packageAcctInterimSeconds != null && packageAcctInterimSeconds > 0) {
            return packageAcctInterimSeconds;
        }
        return acctInterimIntervalSeconds;
    }
}
