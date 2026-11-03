package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.ImportClientResultDto;
import com.ikonex.ibs_api.customer.dto.ImportClientRowDto;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Onboards customers exported from another billing system (CSV) into the importing company.
 *
 * <p>Every row ends in exactly one place in the result:
 * <ul>
 *   <li><b>imported</b> ({@code successCount}): a new customer of the importing company, with its
 *       subscriber, PPPoE account if any, and RADIUS login. Anything an operator still has to act on
 *       (shared phone, unknown package, IP binding to re-add) is listed in {@code warnings}.</li>
 *   <li><b>skipped</b>: the username is already a customer (role 05) of the importing company. It is
 *       left exactly as it is, so re-running a file never rolls back a renewal or a password change.</li>
 *   <li><b>failed</b> ({@code errors}): unusable, with the reason: missing or duplicate username,
 *       unknown connection type, a value too long for its column, or a username / RADIUS login that is
 *       someone else's (staff, investor, deleted account, another company, a voucher or phone login:
 *       RADIUS logins have no company, so they are unique network-wide).</li>
 * </ul>
 *
 * <p>Logins keep working as before the move: the old system's password (optional {@code Password}
 * column, taken verbatim) becomes the RADIUS password and the hashed portal password. A login never
 * gives more access than the old system did: it is open only for an active customer with a future
 * expiry (and, for PPPoE, a package, without which nothing would cut it off). Otherwise a PPPoE login
 * is created suspended (renewal opens it) and a hotspot login expired. Imported hotspot logins have
 * no session in this system (the export has no router or MAC), so they are not renewed: once their
 * paid time ends the customer buys through the captive portal like any new customer.
 *
 * <p>Phones are stored as 254XXXXXXXXX, the form payment callbacks look customers up by, and each
 * number belongs to one account: among new rows sharing one, the most recently active keeps it; a
 * number already held by any account (soft-deleted ones included) stays with its holder.
 *
 * <p>Each batch commits in one transaction (customers, subscribers, PPPoE rows and RADIUS rows); if a
 * batch fails, its rows are retried one by one so only the row at fault is reported. One import runs
 * per company at a time.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ClientImportService {

    private static final int BATCH_SIZE = 500;
    private static final String DEFAULT_PASSWORD_PREFIX = "IBS-";
    private static final String DEFAULT_IP = "127.0.0.1";
    private static final String DEFAULT_PACKAGE = "DEFAULT";
    private static final String DEFAULT_FIRST_NAME = "Imported";
    private static final String CUSTOMER_ROLE = "05";
    private static final String PPPOE = "pppoe";
    private static final String HOTSPOT = "hotspot";
    /** MikroTik IP binding: the device bypasses hotspot login, so there is no RADIUS login to create. */
    private static final String BINDING = "binding";
    private static final Set<String> CONNECTIONS = Set.of(PPPOE, HOTSPOT, BINDING);
    private static final String PASSWORD_HEADER = "Password";
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");
    /** bcrypt only reads the first 72 bytes; Spring's encoder refuses longer input. */
    private static final int BCRYPT_MAX_BYTES = 72;
    /** radcheck.value */
    private static final int RADIUS_VALUE_MAX = 253;
    private static final List<String> REQUIRED_HEADERS = List.of(
            "Username",
            "First name",
            "Last name",
            "Email",
            "Phone",
            "Account #",
            "Connection",
            "Status",
            "Package",
            "NAS",
            "Last online",
            "Expiry"
    );
    /** Column widths of the values a row writes (users, subscribers). */
    private static final Map<String, Integer> MAX_LENGTH = Map.of(
            "Username", 50,
            "First name", 50,
            "Last name", 50,
            "Account #", 100,
            "NAS", 50
    );
    /** users.email */
    private static final int EMAIL_MAX = 100;
    /** A Kenyan mobile number as payments see it. */
    private static final java.util.regex.Pattern MSISDN = java.util.regex.Pattern.compile("254[17][0-9]{8}");
    private static final List<DateTimeFormatter> LOCAL_DATE_TIME_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME
    );
    private static final String PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    /** One import per company at a time (the app runs as a single instance). */
    private static final Map<String, ReentrantLock> RUNNING_IMPORTS = new ConcurrentHashMap<>();

    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountNumbers pppoeAccountNumbers;
    private final SubscriberRepository subscriberRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final NetPackageRepository netPackageRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final RadiusUserService radiusUserService;
    private final HotspotRadiusService hotspotRadiusService;
    private final PasswordEncoder passwordEncoder;
    private final PlatformTransactionManager transactionManager;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;
    private final EntityManager entityManager;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;
    private final com.ikonex.ibs_api.platform.tenancy.TenantRegistry tenantRegistry;

    /**
     * The company every imported row is filed under: the caller's, or the one a SYSADMIN has
     * selected (an import under "all companies" is refused). Routers and packages are matched
     * inside this company only.
     */
    private String importCompany() {
        return companyAssignment.resolveForNewRecord(null);
    }

    private static boolean inCompany(String company, String recordCompany) {
        return recordCompany != null && company.equalsIgnoreCase(recordCompany.trim());
    }

    public ImportClientResultDto importClients(MultipartFile file, boolean dryRun) {
        ImportClientResultDto result = ImportClientResultDto.builder().build();
        if (file == null || file.isEmpty()) {
            result.addError(0, "CSV file is required");
            return result;
        }
        String company = importCompany();   // fails here, before any row is read, when no company is selected

        ReentrantLock lock = RUNNING_IMPORTS.computeIfAbsent(company.toUpperCase(Locale.ROOT), key -> new ReentrantLock());
        if (!lock.tryLock()) {
            result.addError(0, "Another client import for this company is still running; wait for it to finish");
            return result;
        }
        try {
            return run(file, dryRun, company, result);
        } finally {
            lock.unlock();
        }
    }

    private ImportClientResultDto run(MultipartFile file, boolean dryRun, String company, ImportClientResultDto result) {
        List<ImportClientRowDto> rows = parse(file, result);
        if (rows == null) {
            return result;
        }

        Map<String, PppoePackage> pppoePackagesByName = mapByLowercase(
                pppoePackageRepository.findByTenantId(tenantRegistry.getId(company)), PppoePackage::getName);
        Map<String, NetPackage> hotspotPackagesByName = mapByLowercase(
                netPackageRepository.findByCompanyId(company), NetPackage::getPackageName);

        // 1. Classify every row against the database: failed, skipped, or new.
        List<ValidatedImportRow> candidates = new ArrayList<>();
        for (int from = 0; from < rows.size(); from += BATCH_SIZE) {
            List<ImportClientRowDto> chunk = rows.subList(from, Math.min(from + BATCH_SIZE, rows.size()));
            candidates.addAll(classify(chunk, company, pppoePackagesByName, hotspotPackagesByName, result));
        }

        // 2. Contacts shared between new rows: settled over the whole file, among rows that will be written.
        List<ImportClientRowDto> candidateRows = candidates.stream().map(ValidatedImportRow::row).toList();
        List<SharedContact> shared = new ArrayList<>();
        shared.addAll(assignSharedContacts(candidateRows, ImportClientRowDto::getPhone, ImportClientRowDto::setPhone, "Phone", result));
        shared.addAll(assignSharedContacts(candidateRows, r -> lower(r.getEmail()), ImportClientRowDto::setEmail, "Email", result));

        // 3. Write.
        if (dryRun) {
            candidates.forEach(row -> result.addSuccess());
        } else {
            Set<Long> imported = new HashSet<>();
            ForkJoinPool hashing = new ForkJoinPool(Math.max(1, Runtime.getRuntime().availableProcessors() - 1));
            try {
                for (int from = 0; from < candidates.size(); from += BATCH_SIZE) {
                    List<ValidatedImportRow> batch = candidates.subList(from, Math.min(from + BATCH_SIZE, candidates.size()));
                    writeBatch(batch, company, hashing, imported, result);
                    entityManager.clear();   // the batch is committed; keep the request's persistence context small
                }
            } finally {
                hashing.shutdown();
            }
            handOverContactsOfFailedOwners(shared, imported, company, result);
        }

        log.info("[CLIENT_IMPORT] company={} dryRun={} total={} imported={} skipped={} failed={} warnings={} generatedPasswords={}",
                company, dryRun, result.getTotalRows(), result.getSuccessCount(), result.getSkippedCount(),
                result.getFailedCount(), result.getWarnings().size(), result.getGeneratedCredentials().size());
        return result;
    }

    /** Reads the file; returns null when it cannot be used at all (the reason is in the result). */
    private List<ImportClientRowDto> parse(MultipartFile file, ImportClientResultDto result) {
        List<ImportClientRowDto> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            skipByteOrderMark(reader);
            // No trimming in the parser: passwords are taken verbatim. Other fields are trimmed by clean().
            try (CSVParser parser = CSVFormat.DEFAULT.builder()
                    .setHeader()
                    .setSkipHeaderRecord(true)
                    .build()
                    .parse(reader)) {

                Map<String, String> headers = new HashMap<>();
                parser.getHeaderNames().forEach(name -> headers.putIfAbsent(lower(name.trim()), name));
                for (String header : REQUIRED_HEADERS) {
                    if (!headers.containsKey(lower(header))) {
                        result.addError(0, "Missing required CSV header: " + header);
                    }
                }
                if (!result.getErrors().isEmpty()) {
                    return null;
                }
                if (!headers.containsKey(lower(PASSWORD_HEADER))) {
                    result.addWarning(0, "No Password column: hotspot logins use the username as password and "
                            + "PPPoE logins get a generated password (listed in generatedCredentials)");
                }

                Set<String> seenUsernames = new HashSet<>();
                for (CSVRecord record : parser) {
                    result.addTotalRows(1);
                    ParsedRow parsedRow = parseRecord(record, headers, seenUsernames, result);
                    if (!parsedRow.errors().isEmpty()) {
                        result.addError(parsedRow.row().getRowNumber(), String.join("; ", parsedRow.errors()));
                        continue;
                    }
                    rows.add(parsedRow.row());
                }
            }
        } catch (IOException | UncheckedIOException ex) {
            // commons-csv reports malformed quoting as an UncheckedIOException naming the line
            result.addError(0, "Unable to read CSV file: " + rootMessage(ex));
            return null;
        } catch (IllegalArgumentException | IllegalStateException ex) {
            result.addError(0, "Invalid CSV file: " + ex.getMessage());
            return null;
        }
        return rows;
    }

    /** Excel's "CSV UTF-8" starts with a byte order mark, which would otherwise glue onto the first header. */
    private static void skipByteOrderMark(BufferedReader reader) throws IOException {
        reader.mark(1);
        if (reader.read() != '﻿') {
            reader.reset();
        }
    }

    /** The raw value of a column, header matched case- and space-insensitively; null when the column is absent. */
    private static String field(CSVRecord record, Map<String, String> headers, String name) {
        String actual = headers.get(lower(name));
        return actual == null ? null : record.get(actual);
    }

    private ParsedRow parseRecord(CSVRecord record, Map<String, String> headers, Set<String> seenUsernames,
                                  ImportClientResultDto result) {
        List<String> errors = new ArrayList<>();
        long rowNumber = record.getRecordNumber() + 1;
        if (!record.isConsistent()) {
            errors.add("Row has " + record.size() + " columns; the header has " + record.getParser().getHeaderNames().size());
            return new ParsedRow(ImportClientRowDto.builder().rowNumber(rowNumber).build(), errors);
        }
        String username = clean(field(record, headers, "Username"));
        String rawPassword = field(record, headers, PASSWORD_HEADER);
        String password = rawPassword == null || rawPassword.isBlank() ? null : rawPassword;
        String connection = normalizeConnection(clean(field(record, headers, "Connection")));
        List<String> notes = new ArrayList<>();   // reported only if the row ends up imported
        String rawPhone = clean(field(record, headers, "Phone"));
        String phone = firstMsisdn(rawPhone);
        if (rawPhone != null && phone == null) {
            notes.add("Phone '" + rawPhone + "' is not a Kenyan mobile number; imported without phone");
        }
        String email = clean(field(record, headers, "Email"));
        if (email != null && email.length() > EMAIL_MAX) {
            notes.add("Email is longer than " + EMAIL_MAX + " characters; imported without email");
            email = null;
        }

        if (!hasText(username)) {
            errors.add("Username is required");
        } else if (!seenUsernames.add(lower(username))) {
            errors.add("Username is duplicated in CSV");
        }
        if (!hasText(connection)) {
            errors.add("Connection is required");
        } else if (!CONNECTIONS.contains(connection)) {
            errors.add("Connection must be PPPOE, HOTSPOT or BINDING");
        }
        for (Map.Entry<String, Integer> limit : MAX_LENGTH.entrySet()) {
            String value = clean(field(record, headers, limit.getKey()));
            if (value != null && value.length() > limit.getValue()) {
                errors.add(limit.getKey() + " is longer than " + limit.getValue() + " characters");
            }
        }
        if (password != null && (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES
                || password.length() > RADIUS_VALUE_MAX)) {
            errors.add("Password is longer than " + BCRYPT_MAX_BYTES + " bytes");
        }

        // Dates are informational or renewable: an unreadable one is a warning, never a lost customer.
        LocalDateTime lastOnline = parseDateTime(clean(field(record, headers, "Last online")), "Last online", notes);
        LocalDateTime expiry = parseDateTime(clean(field(record, headers, "Expiry")), "Expiry", notes);

        return new ParsedRow(
                ImportClientRowDto.builder()
                        .rowNumber(rowNumber)
                        .username(username)
                        .password(password)
                        .firstName(clean(field(record, headers, "First name")))
                        .lastName(clean(field(record, headers, "Last name")))
                        .email(email)
                        .phone(phone)
                        .accountNumber(clean(field(record, headers, "Account #")))
                        .connection(connection)
                        .active(parseActive(clean(field(record, headers, "Status"))))
                        .packageName(clean(field(record, headers, "Package")))
                        .nas(clean(field(record, headers, "NAS")))
                        .lastOnline(lastOnline)
                        .expiry(expiry)
                        .notes(notes)
                        .build(),
                errors
        );
    }

    /**
     * Looks one chunk up in the database and sorts its rows: failed (reported), skipped (already a
     * customer of this company) or new (returned). Contacts already held in the database are removed
     * from new rows here, so the shared-contact step only arbitrates between rows of the file.
     */
    private List<ValidatedImportRow> classify(List<ImportClientRowDto> rows,
                                              String company,
                                              Map<String, PppoePackage> pppoePackagesByName,
                                              Map<String, NetPackage> hotspotPackagesByName,
                                              ImportClientResultDto result) {
        Set<String> lowerUsernames = collect(rows, r -> lower(r.getUsername()));
        Set<String> radiusUsernames = rows.stream().filter(r -> !BINDING.equals(r.getConnection()))
                .map(ImportClientRowDto::getUsername).filter(this::hasText).collect(Collectors.toSet());
        Set<String> emails = collect(rows, r -> lower(r.getEmail()));
        Set<String> phones = collect(rows, ImportClientRowDto::getPhone);
        Set<String> nasValues = collect(rows, ImportClientRowDto::getNas);

        // Usernames, emails and phones are unique across all companies and include soft-deleted
        // accounts; RADIUS logins have no company at all. These lookups are therefore global, and
        // what belongs to another company, staff or a deleted account is never named back.
        Map<String, CustomerUser> usersByUsername = mapByLowercase(
                lowerUsernames.isEmpty() ? List.of() : customerUserRepository.findAnyByUsernameLowerIn(lowerUsernames), CustomerUser::getUsername);
        Map<String, CustomerUser> usersByEmail = mapByLowercase(
                emails.isEmpty() ? List.of() : customerUserRepository.findAnyByEmailLowerIn(emails), CustomerUser::getEmail);
        Map<String, CustomerUser> usersByPhone = mapByKey(
                phones.isEmpty() ? List.of() : customerUserRepository.findAnyByNormalizedPhoneIn(phones), u -> normalizePhone(u.getPhoneNumber()));
        Set<String> pppoeUsernames = lowerUsernames.isEmpty() ? Set.of() : new HashSet<>(pppoeAccountRepository.findUsernamesLowerIn(lowerUsernames));
        Set<String> radiusLogins = radiusLoginsIn(radiusUsernames);
        Map<String, NetworkDevice> devicesByIp = mapByKey(
                nasValues.isEmpty() ? List.of() : ownRouters(company, networkDeviceRepository.findByIpAddressIn(new ArrayList<>(nasValues))),
                NetworkDevice::getIpAddress);
        Map<String, NetworkDevice> devicesByName = mapByLowercase(
                nasValues.isEmpty() ? List.of() : ownRouters(company, networkDeviceRepository.findByNameIn(new ArrayList<>(nasValues))),
                NetworkDevice::getName);

        List<ValidatedImportRow> candidates = new ArrayList<>();
        for (ImportClientRowDto row : rows) {
            String key = lower(row.getUsername());
            CustomerUser existing = usersByUsername.get(key);
            if (existing != null) {
                String reason = usernameConflict(company, existing);
                if (reason == null) {
                    result.addSkipped(row.getRowNumber(), "Already a customer of this company (" + existing.getUsername()
                            + "); left unchanged");
                } else {
                    result.addError(row.getRowNumber(), reason);
                }
                continue;
            }
            if (!BINDING.equals(row.getConnection()) && pppoeUsernames.contains(key)) {
                result.addError(row.getRowNumber(), "A PPPoE login named " + row.getUsername() + " already exists; rename it in the CSV");
                continue;
            }
            if (!BINDING.equals(row.getConnection()) && radiusLogins.contains(row.getUsername())) {
                result.addError(row.getRowNumber(), "RADIUS login " + row.getUsername()
                        + " is already in use on the network (a voucher, phone or customer login); rename it in the CSV");
                continue;
            }

            row.getNotes().forEach(note -> result.addWarning(row.getRowNumber(), note));
            if (hasText(row.getEmail())) {
                CustomerUser holder = usersByEmail.get(lower(row.getEmail()));
                if (holder != null) {
                    result.addWarning(row.getRowNumber(), "Email " + row.getEmail() + " is already in use by "
                            + describeHolder(company, holder) + "; imported without email");
                    row.setEmail(null);
                }
            }
            if (hasText(row.getPhone())) {
                CustomerUser holder = usersByPhone.get(row.getPhone());
                if (holder != null) {
                    result.addWarning(row.getRowNumber(), "Phone " + row.getPhone() + " is already in use by "
                            + describeHolder(company, holder) + "; imported without phone");
                    row.setPhone(null);
                }
            }

            PppoePackage pppoePackage = null;
            NetPackage hotspotPackage = null;
            if (hasText(row.getPackageName())) {
                if (PPPOE.equals(row.getConnection())) {
                    pppoePackage = pppoePackagesByName.get(lower(row.getPackageName()));
                } else {
                    hotspotPackage = hotspotPackagesByName.get(lower(row.getPackageName()));
                }
                if (pppoePackage == null && hotspotPackage == null) {
                    result.addWarning(row.getRowNumber(), "Package '" + row.getPackageName() + "' does not exist in this company's "
                            + (PPPOE.equals(row.getConnection()) ? "PPPoE" : "hotspot")
                            + " packages; name kept on the subscriber, router default speed until a package is assigned");
                }
            }

            NetworkDevice networkDevice = resolveDevice(row, devicesByIp, devicesByName).orElse(null);
            if (hasText(row.getNas()) && networkDevice == null) {
                result.addWarning(row.getRowNumber(), "NAS '" + row.getNas() + "' matches no router of this company; imported without a router");
            }
            ValidatedImportRow validated = new ValidatedImportRow(row, pppoePackage, hotspotPackage, networkDevice);
            if (BINDING.equals(row.getConnection())) {
                result.addWarning(row.getRowNumber(), "IP binding imported as a customer only; the export has no MAC or IP, "
                        + "so the binding must be added on the router");
            } else if (!loginOpen(validated) && !expiredAsInOldSystem(validated)) {
                // A plain lapsed expiry is not reported: the login is closed exactly as it was before the move.
                result.addWarning(row.getRowNumber(), closedLoginReason(validated));
            }
            candidates.add(validated);
        }
        return candidates;
    }

    /** Null when the existing account is a customer of the importing company (skip); otherwise why the row fails. */
    private static String usernameConflict(String company, CustomerUser existing) {
        if (existing.getDeletedAt() != null) {
            return "Username " + existing.getUsername() + " belongs to a deleted account; restore it or rename the row";
        }
        if (!CUSTOMER_ROLE.equals(existing.getRole())) {
            return "Username " + existing.getUsername() + " belongs to a staff or investor account; rename the row";
        }
        if (!inCompany(company, existing.getCompanyId())) {
            return "Username is already taken: " + existing.getUsername();
        }
        return null;
    }

    /** Names the holder only when it is a live customer of the importing company. */
    private static String describeHolder(String company, CustomerUser holder) {
        boolean ownCustomer = holder.getDeletedAt() == null && CUSTOMER_ROLE.equals(holder.getRole())
                && inCompany(company, holder.getCompanyId());
        return ownCustomer ? "customer " + holder.getUsername() : "another account";
    }

    /** Exact RADIUS usernames already present in radcheck, whoever they belong to (FreeRADIUS matches exactly). */
    private Set<String> radiusLoginsIn(Set<String> usernames) {
        if (usernames.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(namedJdbcTemplate.queryForList(
                "SELECT DISTINCT username FROM radcheck WHERE username IN (:usernames)",
                Map.of("usernames", usernames), String.class));
    }

    /** Only the importing company's routers can serve imported customers. */
    private List<NetworkDevice> ownRouters(String company, List<NetworkDevice> devices) {
        return devices.stream().filter(device -> inCompany(company, device.getCompanyId())).toList();
    }

    /**
     * A phone or email belongs to one account. Among new rows sharing one, the most recently active
     * row (latest of last-online and expiry; earliest row on a tie) keeps it; the rest are imported
     * without it, with a warning naming the row that kept it.
     */
    private List<SharedContact> assignSharedContacts(List<ImportClientRowDto> rows,
                                                     Function<ImportClientRowDto, String> key,
                                                     BiConsumer<ImportClientRowDto, String> setter,
                                                     String label,
                                                     ImportClientResultDto result) {
        Map<String, List<ImportClientRowDto>> byContact = new LinkedHashMap<>();
        for (ImportClientRowDto row : rows) {
            String value = key.apply(row);
            if (hasText(value)) {
                byContact.computeIfAbsent(value, k -> new ArrayList<>()).add(row);
            }
        }
        Comparator<ImportClientRowDto> mostRecentFirst = Comparator
                .comparing(ClientImportService::lastActivity, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparingLong(ImportClientRowDto::getRowNumber);
        List<SharedContact> shared = new ArrayList<>();
        for (Map.Entry<String, List<ImportClientRowDto>> sharing : byContact.entrySet()) {
            if (sharing.getValue().size() < 2) {
                continue;
            }
            List<ImportClientRowDto> ranked = sharing.getValue().stream().sorted(mostRecentFirst).toList();
            ImportClientRowDto owner = ranked.get(0);
            String value = sharing.getKey();
            for (ImportClientRowDto row : ranked.subList(1, ranked.size())) {
                setter.accept(row, null);
                result.addWarning(row.getRowNumber(), label + " " + value + " is shared with " + owner.getUsername()
                        + " (row " + owner.getRowNumber() + "), which keeps it; imported without " + lower(label));
            }
            shared.add(new SharedContact(label, value, ranked));
        }
        return shared;
    }

    /** When the row that kept a shared contact was not imported, the next imported sharer gets it. */
    private void handOverContactsOfFailedOwners(List<SharedContact> shared, Set<Long> imported, String company,
                                                ImportClientResultDto result) {
        for (SharedContact contact : shared) {
            ImportClientRowDto owner = contact.ranked().get(0);
            if (imported.contains(owner.getRowNumber())) {
                continue;
            }
            Optional<ImportClientRowDto> heir = contact.ranked().stream().skip(1)
                    .filter(r -> imported.contains(r.getRowNumber())).findFirst();
            if (heir.isEmpty()) {
                continue;
            }
            String column = "Phone".equals(contact.label()) ? "phone_number" : "email";
            try {
                Integer updated = new TransactionTemplate(transactionManager).execute(status -> namedJdbcTemplate.update(
                        "UPDATE users SET " + column + " = :value WHERE username = :username AND company_id = :company AND "
                                + column + " IS NULL",
                        Map.of("value", contact.value(), "username", heir.get().getUsername(), "company", company)));
                if (updated != null && updated == 1) {
                    result.addWarning(heir.get().getRowNumber(), contact.label() + " " + contact.value() + " given to "
                            + heir.get().getUsername() + " because " + owner.getUsername() + " (row " + owner.getRowNumber()
                            + ") was not imported");
                }
            } catch (RuntimeException ex) {
                log.warn("[CLIENT_IMPORT] could not hand {} over to row {}: {}", contact.label(), heir.get().getRowNumber(), rootMessage(ex));
            }
        }
    }

    private static LocalDateTime lastActivity(ImportClientRowDto row) {
        LocalDateTime lastOnline = row.getLastOnline();
        LocalDateTime expiry = row.getExpiry();
        if (lastOnline == null) {
            return expiry;
        }
        return expiry == null || lastOnline.isAfter(expiry) ? lastOnline : expiry;
    }

    /** One transaction per batch; if it fails, each row gets its own so only the row at fault is lost. */
    private void writeBatch(List<ValidatedImportRow> batch, String company, ForkJoinPool hashing, Set<Long> imported,
                            ImportClientResultDto result) {
        try {
            record(writeInTransaction(batch, company, hashing), imported, result);
        } catch (RuntimeException batchFailure) {
            log.warn("[CLIENT_IMPORT] batch rows {}-{} rolled back ({}); retrying row by row",
                    batch.get(0).row().getRowNumber(), batch.get(batch.size() - 1).row().getRowNumber(),
                    redact(rootMessage(batchFailure), batch));
            entityManager.clear();
            for (ValidatedImportRow row : batch) {
                try {
                    record(writeInTransaction(List.of(row), company, hashing), imported, result);
                } catch (RuntimeException rowFailure) {
                    // Only the redacted message is logged: driver messages can carry the bound password.
                    String reason = redact(rootMessage(rowFailure), List.of(row));
                    log.error("[CLIENT_IMPORT] row {} ({}) not imported: {}", row.row().getRowNumber(), row.row().getUsername(), reason);
                    result.addError(row.row().getRowNumber(), "Not imported: " + reason);
                    entityManager.clear();
                }
            }
        }
    }

    private void record(List<RadiusProvision> provisions, Set<Long> imported, ImportClientResultDto result) {
        for (RadiusProvision provision : provisions) {
            if (provision.generatedPassword() && PPPOE.equals(provision.connection())) {
                result.addGeneratedCredential(provision.rowNumber(), provision.username(), provision.password());
            }
            imported.add(provision.rowNumber());
            result.addSuccess();
        }
    }

    /** Customers, subscribers, PPPoE rows and RADIUS rows commit or roll back together. */
    private List<RadiusProvision> writeInTransaction(List<ValidatedImportRow> rows, String company, ForkJoinPool hashing) {
        Map<ImportClientRowDto, String[]> passwords = hashPasswords(rows, hashing);
        return new TransactionTemplate(transactionManager).execute(status -> {
            List<RadiusProvision> saved = saveRows(rows, company, passwords);
            claimRadiusLogins(saved);
            provisionRadius(saved);
            return saved;
        });
    }

    /**
     * Re-checks, right before writing, that no RADIUS login with these names appeared while the import
     * ran (a voucher sold, a phone login created). The names are locked for the transaction, in a fixed
     * order, so two imports cannot interleave; other writers do not take the lock, which leaves only
     * the milliseconds between this check and the write.
     */
    private void claimRadiusLogins(List<RadiusProvision> provisions) {
        List<String> names = provisions.stream()
                .filter(p -> !BINDING.equals(p.connection()))
                .map(RadiusProvision::username)
                .sorted()
                .toList();
        if (names.isEmpty()) {
            return;
        }
        namedJdbcTemplate.queryForObject(
                "SELECT count(*) FROM (SELECT pg_advisory_xact_lock(h) FROM "
                        + "(SELECT DISTINCT hashtext(n) AS h FROM unnest(CAST(:names AS text[])) AS n ORDER BY 1) AS ordered) AS locked",
                Map.of("names", names.toArray(String[]::new)), Long.class);
        Set<String> taken = radiusLoginsIn(new HashSet<>(names));
        if (!taken.isEmpty()) {
            throw new IllegalStateException("RADIUS login " + String.join(", ", taken)
                    + " was created on the network while the import ran; rename the row");
        }
    }

    /** Plain and bcrypt password per row: the old system's, else a generated one. bcrypt runs off the common pool. */
    private Map<ImportClientRowDto, String[]> hashPasswords(List<ValidatedImportRow> rows, ForkJoinPool hashing) {
        Map<ImportClientRowDto, String[]> passwords = new ConcurrentHashMap<>();
        Runnable work = () -> rows.parallelStream().forEach(r -> {
            String plain = r.row().getPassword();
            boolean generated = false;
            if (!hasText(plain) && HOTSPOT.equals(r.row().getConnection())) {
                plain = r.row().getUsername();   // voucher-style: RADIUS and portal both take the username
            } else if (!hasText(plain)) {
                plain = generatePassword();
                generated = true;
            }
            passwords.put(r.row(), new String[]{plain, passwordEncoder.encode(plain), generated ? "generated" : null});
        });
        try {
            hashing.submit(work).get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Password hashing interrupted", ex);
        } catch (ExecutionException ex) {
            throw new IllegalStateException("Password hashing failed: " + rootMessage(ex));
        }
        return passwords;
    }

    private List<RadiusProvision> saveRows(List<ValidatedImportRow> rows, String companyId, Map<ImportClientRowDto, String[]> passwords) {
        UserPrincipal currentUser = SecurityUtils.getCurrentUser();
        String stationId = currentUser != null ? currentUser.getStationId() : null;
        LocalDate today = LocalDate.now(BUSINESS_ZONE);

        // Entities are built fresh on every attempt: nothing from a rolled-back attempt is reused.
        Map<ImportClientRowDto, CustomerUser> users = new LinkedHashMap<>();
        for (ValidatedImportRow row : rows) {
            users.put(row.row(), CustomerUser.builder()
                    .username(row.row().getUsername())
                    .userid(PPPOE.equals(row.row().getConnection()) ? UUID.randomUUID().toString() : generateUserId())
                    .password(passwords.get(row.row())[1])
                    .role(CUSTOMER_ROLE)
                    .firstname(resolveRequired(row.row().getFirstName(), DEFAULT_FIRST_NAME))
                    .otherName(row.row().getLastName())
                    .email(row.row().getEmail())
                    .phoneNumber(row.row().getPhone())
                    .isActive(isActive(row.row()))
                    .stationId(stationId)
                    .companyId(companyId)
                    .build());
        }
        customerUserRepository.saveAll(users.values());

        List<Subscriber> subscribersToSave = new ArrayList<>();
        List<PppoeAccount> pppoeAccountsToSave = new ArrayList<>();
        List<PppoeSubscription> pppoeSubscriptionsToSave = new ArrayList<>();
        for (ValidatedImportRow row : rows) {
            CustomerUser user = users.get(row.row());
            boolean active = isActive(row.row());
            subscribersToSave.add(Subscriber.builder()
                    .userIdxno(user.getIdxno())
                    .acno(resolveRequired(row.row().getAccountNumber(), row.row().getUsername()))
                    .ip(DEFAULT_IP)
                    .packageName(resolvePackageName(row))
                    .custtype(row.row().getConnection())
                    .isSubActive(active)
                    .lastActiveDate(row.row().getLastOnline())
                    .expiryDate(row.row().getExpiry())
                    .accesspoint(resolveAccessPoint(row))
                    .stationId(stationId)
                    .companyId(companyId)
                    .build());

            if (PPPOE.equals(row.row().getConnection())) {
                UUID customerId = UUID.fromString(user.getUserid());
                PppoeAccount account = PppoeAccount.builder()
                        .customerId(customerId)
                        .customerIdxno(user.getIdxno())
                        .username(row.row().getUsername())
                        .passwordHash(user.getPassword())
                        .networkDeviceId(row.networkDevice() != null ? row.networkDevice().getId() : null)
                        .routerIp(resolveRouterIp(row))
                        .physicalLocation(resolveRequired(row.networkDevice() != null ? row.networkDevice().getLocation() : null, "Imported"))
                        // A closed login is a suspended account: SubscriptionService re-enables RADIUS on
                        // renewal only for SUSPENDED accounts (dashboard renew, cash payment, M-Pesa).
                        .status(loginOpen(row) ? PppoeAccountStatus.ACTIVE : PppoeAccountStatus.SUSPENDED)
                        .isActive(loginOpen(row))
                        .stationId(parseStationIdToLong(stationId))
                        .companyId(companyId)
                        .build();
                pppoeAccountNumbers.assign(account);
                pppoeAccountsToSave.add(account);
                if (row.pppoePackage() != null) {
                    // Paid time is exactly what the old system gave: no expiry means none. A renewal
                    // extends from max(expiry, today), so a future date here would be free days.
                    LocalDate expiryDate = row.row().getExpiry() != null && active ? row.row().getExpiry().toLocalDate() : today;
                    PppoeSubscriptionStatus status = !active ? PppoeSubscriptionStatus.SUSPENDED
                            : loginOpen(row) ? PppoeSubscriptionStatus.ACTIVE : PppoeSubscriptionStatus.EXPIRED;
                    pppoeSubscriptionsToSave.add(PppoeSubscription.builder()
                            .customerId(customerId)
                            .customerIdxno(user.getIdxno())
                            .account(account)
                            .packageId(row.pppoePackage().getId())
                            .startDate(today)
                            .expiryDate(expiryDate)
                            .status(status)
                            .isActive(status == PppoeSubscriptionStatus.ACTIVE)
                            .build());
                }
            }
        }

        subscriberRepository.saveAll(subscribersToSave);
        if (!pppoeAccountsToSave.isEmpty()) {
            pppoeAccountRepository.saveAll(pppoeAccountsToSave);
        }
        if (!pppoeSubscriptionsToSave.isEmpty()) {
            pppoeSubscriptionRepository.saveAll(pppoeSubscriptionsToSave);
        }
        return rows.stream()
                .map(row -> new RadiusProvision(
                        row.row().getRowNumber(),
                        row.row().getConnection(),
                        row.row().getUsername(),
                        passwords.get(row.row())[0],
                        passwords.get(row.row())[2] != null,
                        resolveRateLimit(row),
                        resolveConcurrentLimit(row),
                        radiusExpiry(row),
                        loginOpen(row)
                ))
                .toList();
    }

    /**
     * Whether the imported login may be used now: an active customer with a future expiry. A PPPoE
     * login also needs a package: without a subscription nothing would ever cut it off.
     */
    private static boolean loginOpen(ValidatedImportRow row) {
        ImportClientRowDto r = row.row();
        boolean paid = isActive(r) && r.getExpiry() != null && r.getExpiry().isAfter(LocalDateTime.now(BUSINESS_ZONE));
        return paid && (!PPPOE.equals(r.getConnection()) || row.pppoePackage() != null);
    }

    /**
     * The RADIUS expiry: the export's own date when the login is open or already lapsed (so RADIUS
     * keeps the true date), else now (no expiry, not active, or a PPPoE login with no package).
     */
    private static LocalDateTime radiusExpiry(ValidatedImportRow row) {
        if (loginOpen(row) || expiredAsInOldSystem(row)) {
            return row.row().getExpiry();
        }
        return LocalDateTime.now(BUSINESS_ZONE);
    }

    /** Active in the export with an expiry that has already passed: closed in the old system too. */
    private static boolean expiredAsInOldSystem(ValidatedImportRow row) {
        ImportClientRowDto r = row.row();
        return isActive(r) && r.getExpiry() != null && !r.getExpiry().isAfter(LocalDateTime.now(BUSINESS_ZONE));
    }

    private static String closedLoginReason(ValidatedImportRow row) {
        ImportClientRowDto r = row.row();
        boolean pppoe = PPPOE.equals(r.getConnection());
        String closed = pppoe
                ? "login created suspended; renewing the subscription opens it"
                : "login created expired; the customer buys a package in the captive portal (imported hotspot logins are not renewed)";
        if (!isActive(r)) {
            return "Not active in the old system; " + closed;
        }
        if (r.getExpiry() == null) {
            return "No paid time in the export; " + closed;
        }
        if (!r.getExpiry().isAfter(LocalDateTime.now(BUSINESS_ZONE))) {
            return "Expired " + r.getExpiry() + "; " + closed;
        }
        return "PPPoE customer paid until " + r.getExpiry() + " has no PPPoE package in this company, so nothing would cut "
                + "the login off; login created suspended: create the package and renew the customer onto it";
    }

    /** Every hotspot and PPPoE row gets its login; IP bindings have none. */
    private void provisionRadius(List<RadiusProvision> provisions) {
        List<RadiusUserService.RadiusUserBatchRequest> pppoeBatch = new ArrayList<>();
        List<HotspotRadiusService.HotspotRadiusBatchRequest> hotspotBatch = new ArrayList<>();
        for (RadiusProvision provision : provisions) {
            if (PPPOE.equals(provision.connection())) {
                pppoeBatch.add(new RadiusUserService.RadiusUserBatchRequest(
                        provision.username(),
                        provision.password(),
                        provision.rateLimit(),
                        provision.expiryDate()
                ));
            } else if (HOTSPOT.equals(provision.connection())) {
                hotspotBatch.add(new HotspotRadiusService.HotspotRadiusBatchRequest(
                        provision.username(),           // login username
                        provision.rateLimit(),
                        provision.expiryDate(),
                        provision.concurrentLimit(),
                        null,                           // macAddress
                        null,                           // phoneNumber: no phone-alias login for imported accounts
                        null, null, null, null,
                        false,
                        provision.password()            // old system's password, or the username (voucher-style)
                ));
            }
        }
        if (!pppoeBatch.isEmpty()) {
            radiusUserService.createUsersBatch(pppoeBatch);
            // A closed PPPoE login is disabled (Auth-Type Reject); its Expiration is written with the plan.
            // A renewal rewrites the user's radcheck rows, which re-enables it.
            provisions.stream()
                    .filter(p -> PPPOE.equals(p.connection()) && !p.open())
                    .forEach(p -> radiusUserService.disableUser(p.username()));
        }
        if (!hotspotBatch.isEmpty()) {
            hotspotRadiusService.createHotspotUsersBatch(hotspotBatch);
        }
    }

    private String resolvePackageName(ValidatedImportRow row) {
        if (row.pppoePackage() != null) {
            return row.pppoePackage().getName();
        }
        if (row.hotspotPackage() != null) {
            return row.hotspotPackage().getPackageName();
        }
        return resolveRequired(row.row().getPackageName(), DEFAULT_PACKAGE);
    }

    /** MikroTik rate limit from the matched package; null (router profile default) when there is none. */
    private String resolveRateLimit(ValidatedImportRow row) {
        if (row.pppoePackage() != null && hasText(row.pppoePackage().getMikrotikRateLimit())) {
            return row.pppoePackage().getMikrotikRateLimit();
        }
        NetPackage pkg = row.hotspotPackage();
        if (pkg != null) {
            if (hasText(pkg.getRateLimit())) {
                return pkg.getRateLimit();
            }
            if (pkg.getSpeedUpload() != null && pkg.getSpeedDownload() != null) {
                String unit = pkg.getBandwidthType() != null ? pkg.getBandwidthType().toLowerCase(Locale.ROOT) : "mbps";
                String suffix = unit.contains("k") ? "K" : "M";
                return pkg.getSpeedUpload() + suffix + "/" + pkg.getSpeedDownload() + suffix;
            }
        }
        return null;
    }

    private int resolveConcurrentLimit(ValidatedImportRow row) {
        NetPackage pkg = row.hotspotPackage();
        return pkg != null && pkg.getMaxDevices() != null && pkg.getMaxDevices() > 0 ? pkg.getMaxDevices() : 1;
    }

    private String resolveAccessPoint(ValidatedImportRow row) {
        if (row.networkDevice() == null) {
            return row.row().getNas();
        }
        return hasText(row.networkDevice().getName()) ? row.networkDevice().getName() : row.networkDevice().getIpAddress();
    }

    private String resolveRouterIp(ValidatedImportRow row) {
        if (row.networkDevice() != null && hasText(row.networkDevice().getIpAddress())) {
            return row.networkDevice().getIpAddress();
        }
        if (hasText(row.row().getNas())) {
            return row.row().getNas();
        }
        return DEFAULT_IP;
    }

    private Optional<NetworkDevice> resolveDevice(ImportClientRowDto row,
                                                  Map<String, NetworkDevice> devicesByIp,
                                                  Map<String, NetworkDevice> devicesByName) {
        if (!hasText(row.getNas())) {
            return Optional.empty();
        }
        NetworkDevice byIp = devicesByIp.get(row.getNas());
        if (byIp != null) {
            return Optional.of(byIp);
        }
        return Optional.ofNullable(devicesByName.get(lower(row.getNas())));
    }

    private static boolean isActive(ImportClientRowDto row) {
        return row.getActive() == null || Boolean.TRUE.equals(row.getActive());
    }

    /**
     * The first valid mobile number in a phone field ("0712 345 678", "+254712345678",
     * "0712345678 / 0722345678"), as 254XXXXXXXXX; null when there is none.
     */
    static String firstMsisdn(String field) {
        if (field == null) {
            return null;
        }
        String whole = normalizePhone(field);
        if (whole != null && MSISDN.matcher(whole).matches()) {
            return whole;
        }
        // separators first ("0712 345 678, 0722 345 678"), then bare whitespace ("0712345678 0722345678")
        for (String separators : List.of("[,;/|]", "\\s+")) {
            for (String part : field.split(separators)) {
                String candidate = normalizePhone(part);
                if (candidate != null && MSISDN.matcher(candidate).matches()) {
                    return candidate;
                }
            }
        }
        return null;
    }

    /**
     * Same rule as CustomerUserRepository#findByNormalizedPhone, so stored values and the lookup
     * agree: digits only; 0XXXXXXXXX and 7/1XXXXXXXX become 254XXXXXXXXX; anything else stays digits.
     * Payment callbacks look customers up by 254XXXXXXXXX.
     */
    static String normalizePhone(String phone) {
        if (phone == null) {
            return null;
        }
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return null;
        }
        if (digits.matches("0[0-9]{9}")) {
            return "254" + digits.substring(1);
        }
        if (digits.matches("[17][0-9]{8}")) {
            return "254" + digits;
        }
        return digits;
    }

    /**
     * Local times are business time (EAT). A time with an offset is converted to EAT, so
     * "2026-04-14T20:34:15+03:00" and "2026-04-14T17:34:15Z" give the same expiry. An unreadable
     * value is a warning and counts as absent.
     */
    private LocalDateTime parseDateTime(String value, String field, List<String> notes) {
        if (!hasText(value)) {
            return null;
        }
        for (DateTimeFormatter formatter : LOCAL_DATE_TIME_FORMATTERS) {
            try {
                return LocalDateTime.parse(value, formatter);
            } catch (DateTimeParseException ignored) {
            }
        }
        try {
            return OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                    .atZoneSameInstant(BUSINESS_ZONE)
                    .toLocalDateTime();
        } catch (DateTimeParseException ignored) {
        }
        try {
            return LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE).atStartOfDay();
        } catch (DateTimeParseException ignored) {
        }
        notes.add(field + " '" + value + "' is not a date; treated as empty");
        return null;
    }

    private String normalizeConnection(String value) {
        if (!hasText(value)) {
            return null;
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private Boolean parseActive(String value) {
        if (!hasText(value)) {
            return null;
        }
        return "active".equalsIgnoreCase(value);
    }

    private String generateUserId() {
        return "U-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
    }

    private String generatePassword() {
        StringBuilder password = new StringBuilder(DEFAULT_PASSWORD_PREFIX);
        for (int i = 0; i < 12; i++) {
            password.append(PASSWORD_ALPHABET.charAt(SECURE_RANDOM.nextInt(PASSWORD_ALPHABET.length())));
        }
        return password.toString();
    }

    private String resolveRequired(String value, String fallback) {
        return hasText(value) ? value : fallback;
    }

    private Long parseStationIdToLong(String stationId) {
        if (!hasText(stationId)) {
            return null;
        }
        try {
            return Long.parseLong(stationId.trim());
        } catch (NumberFormatException ex) {
            log.warn("[CLIENT_IMPORT] stationId '{}' is not numeric; storing null on PppoeAccount", stationId);
            return null;
        }
    }

    /** Removes the rows' passwords from a message: driver errors echo bound values. */
    private static String redact(String message, List<ValidatedImportRow> rows) {
        String redacted = message;
        for (ValidatedImportRow row : rows) {
            String password = row.row().getPassword();
            if (password != null && !password.isEmpty() && redacted.contains(password)) {
                redacted = redacted.replace(password, "***");
            }
        }
        return redacted;
    }

    private static String rootMessage(Throwable ex) {
        Throwable root = ex;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage() != null ? root.getMessage() : root.getClass().getSimpleName();
        int newline = message.indexOf('\n');
        return newline > 0 ? message.substring(0, newline) : message;
    }

    private Set<String> collect(List<ImportClientRowDto> rows, Function<ImportClientRowDto, String> getter) {
        return rows.stream().map(getter).filter(this::hasText).collect(Collectors.toSet());
    }

    private String clean(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value.trim();
        return cleaned.isEmpty() ? null : cleaned;
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private <T> Map<String, T> mapByLowercase(Collection<T> values, Function<T, String> keyExtractor) {
        return values.stream()
                .filter(Objects::nonNull)
                .filter(value -> hasText(keyExtractor.apply(value)))
                .collect(Collectors.toMap(
                        value -> lower(keyExtractor.apply(value)),
                        Function.identity(),
                        (left, right) -> left
                ));
    }

    private <T> Map<String, T> mapByKey(Collection<T> values, Function<T, String> keyExtractor) {
        return values.stream()
                .filter(Objects::nonNull)
                .filter(value -> hasText(keyExtractor.apply(value)))
                .collect(Collectors.toMap(
                        keyExtractor,
                        Function.identity(),
                        (left, right) -> left
                ));
    }

    private record ParsedRow(ImportClientRowDto row, List<String> errors) {
    }

    private record SharedContact(String label, String value, List<ImportClientRowDto> ranked) {
    }

    private record RadiusProvision(
            long rowNumber,
            String connection,
            String username,
            String password,
            boolean generatedPassword,
            String rateLimit,
            int concurrentLimit,
            LocalDateTime expiryDate,
            boolean open) {
    }

    private record ValidatedImportRow(
            ImportClientRowDto row,
            PppoePackage pppoePackage,
            NetPackage hotspotPackage,
            NetworkDevice networkDevice) {
    }
}
