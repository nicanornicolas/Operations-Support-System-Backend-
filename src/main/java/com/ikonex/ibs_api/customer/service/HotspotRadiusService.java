package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.radius.service.RadiusLoginEntries;
import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.radius.service.RadiusPasswordHashService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    private static final ZoneId RADIUS_ZONE = ZoneId.of("Africa/Nairobi");
    private static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbcTemplate;
    private final RadiusPasswordHashService passwordHashService;

    @Value("${radius.acct-interim-interval-seconds:300}")
    private int acctInterimIntervalSeconds = 300;

    /** Acct-Interim-Interval must be positive and within sane bounds. */
    private static final int MIN_ACCT_INTERIM_SECONDS = 60;   // 1 minute
    private static final int MAX_ACCT_INTERIM_SECONDS = 86400; // 24 hours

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
            Integer packageAcctInterimSeconds,
            boolean isTvPackage,
            /** Login password; null means the voucher code is the password (voucher-style login). */
            String password
    ) {
        public HotspotRadiusBatchRequest(
                String voucherCode,
                String rateLimit,
                LocalDateTime expiryDate,
                Integer concurrentUserLimit,
                String macAddress,
                String phoneNumber,
                Integer idleTimeoutSeconds,
                Integer dataCapMb,
                String loginTimeWindow,
                Integer packageAcctInterimSeconds,
                boolean isTvPackage
        ) {
            this(voucherCode, rateLimit, expiryDate, concurrentUserLimit, macAddress, phoneNumber,
                    idleTimeoutSeconds, dataCapMb, loginTimeWindow, packageAcctInterimSeconds, isTvPackage, null);
        }

        public HotspotRadiusBatchRequest(
                String voucherCode,
                String rateLimit,
                LocalDateTime expiryDate,
                Integer concurrentUserLimit
        ) {
            this(voucherCode, rateLimit, expiryDate, concurrentUserLimit, null, null, null, null, null, null, false);
        }

        public HotspotRadiusBatchRequest(
                String voucherCode,
                String rateLimit,
                LocalDateTime expiryDate,
                Integer concurrentUserLimit,
                String macAddress,
                String phoneNumber
        ) {
            this(voucherCode, rateLimit, expiryDate, concurrentUserLimit, macAddress, phoneNumber, null, null, null, null, false);
        }

        public HotspotRadiusBatchRequest(
                String voucherCode,
                String rateLimit,
                LocalDateTime expiryDate,
                Integer concurrentUserLimit,
                String macAddress,
                String phoneNumber,
                boolean isTvPackage
        ) {
            this(voucherCode, rateLimit, expiryDate, concurrentUserLimit, macAddress, phoneNumber, null, null, null, null, isTvPackage);
        }

        public HotspotRadiusBatchRequest(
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
            this(voucherCode, rateLimit, expiryDate, concurrentUserLimit, macAddress, phoneNumber, idleTimeoutSeconds, dataCapMb, loginTimeWindow, packageAcctInterimSeconds, false);
        }
    }

    @Transactional
    public void createHotspotUser(String voucherCode,
                                  String rateLimit,
                                  LocalDateTime expiryDate,
                                  Integer concurrentUserLimit) {
        createHotspotUser(voucherCode, rateLimit, expiryDate, concurrentUserLimit, null, null);
    }

    @Transactional
    public void createHotspotUser(String voucherCode,
                                  String rateLimit,
                                  LocalDateTime expiryDate,
                                  Integer concurrentUserLimit,
                                  String macAddress,
                                  String phoneNumber) {
        createHotspotUsersBatch(List.of(new HotspotRadiusBatchRequest(
                voucherCode, rateLimit, expiryDate, concurrentUserLimit, macAddress, phoneNumber)));
    }

    @Transactional
    public void createHotspotUsersBatch(List<HotspotRadiusBatchRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return;
        }

        List<String> usernamesToDelete = new ArrayList<>();
        for (HotspotRadiusBatchRequest r : requests) {
            usernamesToDelete.addAll(resolveUsernames(r));
        }

        if (!usernamesToDelete.isEmpty()) {
            RadiusLoginEntries.claim(jdbcTemplate, usernamesToDelete);
            List<Object[]> deleteArgs = usernamesToDelete.stream()
                    .map(u -> new Object[]{ u })
                    .toList();
            jdbcTemplate.batchUpdate("DELETE FROM radcheck WHERE username = ?", deleteArgs);
            jdbcTemplate.batchUpdate("DELETE FROM radreply WHERE username = ?", deleteArgs);
        }

        List<Object[]> passwordInserts = new ArrayList<>();
        List<Object[]> simultaneousUseInserts = new ArrayList<>();
        List<Object[]> rateLimitInserts = new ArrayList<>();
        List<Object[]> expirationInserts = new ArrayList<>();
        List<Object[]> sessionTimeoutInserts = new ArrayList<>();
        List<Object[]> acctInterimInserts = new ArrayList<>();
        List<Object[]> idleTimeoutInserts = new ArrayList<>();
        List<Object[]> maxOctetsInserts = new ArrayList<>();
        List<Object[]> loginTimeInserts = new ArrayList<>();
        List<Object[]> vlanIdInserts = new ArrayList<>();
        List<Object[]> igmpPolicyInserts = new ArrayList<>();

        Instant now = Instant.now();

        for (HotspotRadiusBatchRequest r : requests) {
            List<String> targetUsernames = resolveUsernames(r);
            int effectiveAcctInterim = resolveAcctInterim(r.packageAcctInterimSeconds());

            int resolvedLimit = r.concurrentUserLimit() != null && r.concurrentUserLimit() > 0
                    ? r.concurrentUserLimit()
                    : 1;
            String limitStr = String.valueOf(resolvedLimit);

            for (String username : targetUsernames) {
                boolean isMacUsername = username.matches("^([0-9A-F]{2}:){5}[0-9A-F]{2}$");
                String plaintextPassword = isMacUsername
                        ? username
                        : (r.password() != null && !r.password().isBlank() ? r.password() : r.voucherCode());
                var tripleHashes = passwordHashService.generateTripleHashes(plaintextPassword);
                passwordInserts.add(new Object[]{ username, "Cleartext-Password", plaintextPassword });
                if (!isMacUsername) {
                    passwordInserts.add(new Object[]{ username, "NT-Password", tripleHashes.ntPassword() });
                    passwordInserts.add(new Object[]{ username, "MD5-Password", tripleHashes.md5Password() });
                }

                simultaneousUseInserts.add(new Object[]{ username, limitStr });

                if (isValidMikrotikRateLimit(r.rateLimit())) {
                    rateLimitInserts.add(new Object[]{ username, r.rateLimit().trim() });
                } else if (r.rateLimit() != null) {
                    // "default" (package without speeds) or a leaked "string" placeholder makes
                    // RouterOS fail queue creation after Access-Accept: authenticated, no traffic.
                    // Omitting the attribute falls back to the router's hotspot user profile.
                    log.warn("[Hotspot-Radius] Skipping invalid Mikrotik-Rate-Limit '{}' for username {}",
                            r.rateLimit(), username);
                }

                if (r.expiryDate() != null) {
                    String expirationVal = r.expiryDate().atZone(RADIUS_ZONE)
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
                if (r.loginTimeWindow() != null && !r.loginTimeWindow().isBlank()
                        && !r.loginTimeWindow().equalsIgnoreCase("string")) {
                    loginTimeInserts.add(new Object[]{ username, r.loginTimeWindow().trim() });
                }

                if (r.isTvPackage()) {
                    vlanIdInserts.add(new Object[]{ username, "30" });
                    igmpPolicyInserts.add(new Object[]{ username, "1" });
                    log.info("[Hotspot-Radius] Adding TV package attributes (VLAN 30, IGMP) for username: {}", username);
                }
            }
        }

        if (!passwordInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "DELETE FROM radcheck WHERE username = ? AND attribute IN ('Cleartext-Password','NT-Password','MD5-Password')",
                    passwordInserts.stream().map(p -> new Object[]{ p[0] }).toList()
            );
        }
        if (!passwordInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, ?, ':=', ?)",
                    passwordInserts
            );
        }
        if (!simultaneousUseInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "DELETE FROM radcheck WHERE username = ? AND attribute = 'Simultaneous-Use'",
                    simultaneousUseInserts.stream().map(p -> new Object[]{ p[0] }).toList()
            );
        }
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
                    "DELETE FROM radcheck WHERE username = ? AND attribute = 'Expiration'",
                    expirationInserts.stream().map(p -> new Object[]{ p[0] }).toList()
            );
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
                    "DELETE FROM radcheck WHERE username = ? AND attribute = 'Max-Octets'",
                    maxOctetsInserts.stream().map(p -> new Object[]{ p[0] }).toList()
            );
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Max-Octets', ':=', ?)",
                    maxOctetsInserts
            );
        }
        if (!loginTimeInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "DELETE FROM radcheck WHERE username = ? AND attribute = 'Login-Time'",
                    loginTimeInserts.stream().map(p -> new Object[]{ p[0] }).toList()
            );
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Login-Time', ':=', ?)",
                    loginTimeInserts
            );
        }
        if (!vlanIdInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Tunnel-Private-Group-ID', ':=', ?)",
                    vlanIdInserts
            );
            log.info("[Hotspot-Radius] Inserted VLAN 30 attributes for TV packages");
        }
        if (!igmpPolicyInserts.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Group', ':=', ?)",
                    igmpPolicyInserts
            );
            log.info("[Hotspot-Radius] Inserted IGMP policy attributes for TV packages");
        }

        log.info("[Hotspot-Radius] Created RADIUS users batch of size: {} with PAP/CHAP/MS-CHAPv2 password forms", requests.size());
    }

    /**
     * True when the voucher can still sign in through RADIUS and has no data limit. Staff
     * disconnects and data-limit cut-offs remove the login, so a session that still has one
     * was ended by the network (a router Stop), not by a decision.
     */
    public boolean hasUncappedLogin(String voucherCode) {
        if (voucherCode == null || voucherCode.isBlank()) {
            return false;
        }
        Boolean found = jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM radcheck WHERE username = ?)
                   AND NOT EXISTS (SELECT 1 FROM radcheck WHERE username = ? AND attribute = 'Max-Octets')
                """, Boolean.class, voucherCode, voucherCode);
        return Boolean.TRUE.equals(found);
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
        if (r.macAddress() != null && !r.macAddress().isBlank()
                && !r.macAddress().equalsIgnoreCase(r.voucherCode())) {
            String normalizedMac = MacUtils.normalize(r.macAddress());
            if (!normalizedMac.equals(r.voucherCode())) {
                usernames.add(normalizedMac);
            }
        }
        if (r.phoneNumber() != null && !r.phoneNumber().isBlank() && !"MANUAL".equalsIgnoreCase(r.phoneNumber())) {
            usernames.add(normalizePhoneForRadius(r.phoneNumber()));
        }
        return usernames.stream().distinct().toList();
    }

    /** RouterOS rate-limit: rx[/tx] with optional k/M/G suffix, optionally followed by burst fields. */
    private static final java.util.regex.Pattern MIKROTIK_RATE_LIMIT =
            java.util.regex.Pattern.compile("^\\d+[kKmMgG]?(/\\d+[kKmMgG]?)?(\\s+\\S.*)?$");

    private boolean isValidMikrotikRateLimit(String rateLimit) {
        return rateLimit != null && MIKROTIK_RATE_LIMIT.matcher(rateLimit.trim()).matches();
    }

    private int resolveAcctInterim(Integer packageAcctInterimSeconds) {
        int raw = (packageAcctInterimSeconds != null && packageAcctInterimSeconds > 0)
                ? packageAcctInterimSeconds
                : acctInterimIntervalSeconds;
        return Math.max(MIN_ACCT_INTERIM_SECONDS, Math.min(raw, MAX_ACCT_INTERIM_SECONDS));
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

    @Transactional
    public void createHotspotUserWithPhoneAndMac(String voucherCode,
                                                 String phoneNumber,
                                                 String macAddress,
                                                 String rateLimit,
                                                 LocalDateTime expiryDate,
                                                 Integer concurrentUserLimit) {
        List<HotspotRadiusBatchRequest> requests = new ArrayList<>();
        requests.add(new HotspotRadiusBatchRequest(
                voucherCode,
                rateLimit,
                expiryDate,
                concurrentUserLimit,
                macAddress,
                phoneNumber
        ));
        createHotspotUsersBatch(requests);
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

    @Transactional
    public void provisionHotspotSubscriber(String phone, String macAddress, String voucher, int durationSeconds, String rateLimit) {
        LocalDateTime expiry = LocalDateTime.now().plusSeconds(durationSeconds);
        createHotspotUserWithPhoneAndMac(voucher, phone, macAddress, rateLimit, expiry, 1);
        log.info("[Hotspot-Radius] Provisioned subscriber — phone: {}, voucher: {}, duration: {}s, rate: {}",
                phone, voucher, durationSeconds, rateLimit);
    }
}
