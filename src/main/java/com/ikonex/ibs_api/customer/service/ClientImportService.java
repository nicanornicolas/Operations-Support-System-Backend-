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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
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
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
public class ClientImportService {

    private static final int BATCH_SIZE = 500;
    private static final String DEFAULT_PASSWORD_PREFIX = "IBS-";
    private static final String DEFAULT_IP = "127.0.0.1";
    private static final String DEFAULT_PACKAGE = "DEFAULT";
    private static final String DEFAULT_FIRST_NAME = "Imported";
    private static final String DEFAULT_ROLE = "05";
    private static final String PPPOE = "pppoe";
    private static final String HOTSPOT = "hotspot";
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
    private static final List<DateTimeFormatter> LOCAL_DATE_TIME_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME
    );
    private static final String PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final CustomerUserRepository customerUserRepository;
    private final SubscriberRepository subscriberRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final RadiusUserService radiusUserService;
    private final HotspotRadiusService hotspotRadiusService;
    private final PasswordEncoder passwordEncoder;
    private final PlatformTransactionManager transactionManager;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;
    private final com.ikonex.ibs_api.platform.tenancy.TenantRegistry tenantRegistry;

    /**
     * The company every imported row is filed under: the caller's, or the one a SYSADMIN has
     * selected (an import under "all companies" is refused). Existing customers, routers and
     * packages are matched inside this company only.
     */
    private String importCompany() {
        return companyAssignment.resolveForNewRecord(null);
    }

    private boolean inImportCompany(String recordCompany) {
        return recordCompany != null && importCompany().equalsIgnoreCase(recordCompany.trim());
    }

    public ImportClientResultDto importClients(MultipartFile file, boolean dryRun) {
        ImportClientResultDto result = ImportClientResultDto.builder().build();
        if (file == null || file.isEmpty()) {
            result.addError(0, "CSV file is required");
            return result;
        }
        String company = importCompany();   // fails here, before any row is read, when no company is selected

        Set<String> seenUsernames = new HashSet<>();
        Set<String> seenEmails = new HashSet<>();
        Set<String> seenPhones = new HashSet<>();
        List<ImportClientRowDto> batch = new ArrayList<>(BATCH_SIZE);

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8));
             CSVParser parser = CSVFormat.DEFAULT.builder()
                     .setHeader()
                     .setSkipHeaderRecord(true)
                     .setTrim(true)
                     .setIgnoreSurroundingSpaces(true)
                     .build()
                     .parse(reader)) {

            validateHeaders(parser, result);
            if (!result.getErrors().isEmpty()) {
                return result;
            }

            Map<String, PppoePackage> packagesByName = mapByLowercase(
                    pppoePackageRepository.findByTenantId(tenantRegistry.getId(company)), PppoePackage::getName);

            for (CSVRecord record : parser) {
                result.addTotalRows(1);
                ParsedRow parsedRow = parseRecord(record, seenUsernames, seenEmails, seenPhones);
                if (!parsedRow.errors().isEmpty()) {
                    result.addError(record.getRecordNumber() + 1, String.join("; ", parsedRow.errors()));
                    continue;
                }

                batch.add(parsedRow.row());
                if (batch.size() == BATCH_SIZE) {
                    processBatch(batch, dryRun, result, packagesByName);
                    batch.clear();
                }
            }

            if (!batch.isEmpty()) {
                processBatch(batch, dryRun, result, packagesByName);
            }
        } catch (IOException ex) {
            result.addError(0, "Unable to read CSV file: " + ex.getMessage());
        } catch (IllegalArgumentException ex) {
            result.addError(0, "Invalid CSV file: " + ex.getMessage());
        }

        return result;
    }

    private void validateHeaders(CSVParser parser, ImportClientResultDto result) {
        Set<String> actualHeaders = parser.getHeaderMap().keySet();
        for (String header : REQUIRED_HEADERS) {
            if (!actualHeaders.contains(header)) {
                result.addError(0, "Missing required CSV header: " + header);
            }
        }
    }

    private ParsedRow parseRecord(CSVRecord record,
                                  Set<String> seenUsernames,
                                  Set<String> seenEmails,
                                  Set<String> seenPhones) {
        List<String> errors = new ArrayList<>();
        long rowNumber = record.getRecordNumber() + 1;
        String username = clean(record.get("Username"));
        String firstName = clean(record.get("First name"));
        String lastName = clean(record.get("Last name"));
        String email = clean(record.get("Email"));
        String phone = clean(record.get("Phone"));
        String accountNumber = clean(record.get("Account #"));
        String connection = normalizeConnection(clean(record.get("Connection")));
        String status = clean(record.get("Status"));
        String packageName = clean(record.get("Package"));
        String nas = clean(record.get("NAS"));
        LocalDateTime lastOnline = parseDateTime(clean(record.get("Last online")), "Last online", errors);
        LocalDateTime expiry = parseDateTime(clean(record.get("Expiry")), "Expiry", errors);

        if (!hasText(username)) {
            errors.add("Username is required");
        } else if (!seenUsernames.add(username.toLowerCase(Locale.ROOT))) {
            errors.add("Username is duplicated in CSV");
        }

        if (!hasText(connection)) {
            errors.add("Connection is required");
        } else if (!PPPOE.equals(connection) && !HOTSPOT.equals(connection)) {
            errors.add("Connection must be PPPOE or HOTSPOT");
        }

        if (hasText(email) && !seenEmails.add(email.toLowerCase(Locale.ROOT))) {
            errors.add("Email is duplicated in CSV");
        }
        if (hasText(phone) && !seenPhones.add(phone)) {
            errors.add("Phone is duplicated in CSV");
        }

        return new ParsedRow(
                ImportClientRowDto.builder()
                        .rowNumber(rowNumber)
                        .username(username)
                        .firstName(firstName)
                        .lastName(lastName)
                        .email(email)
                        .phone(phone)
                        .accountNumber(accountNumber)
                        .connection(connection)
                        .active(parseActive(status))
                        .packageName(packageName)
                        .nas(nas)
                        .lastOnline(lastOnline)
                        .expiry(expiry)
                        .build(),
                errors
        );
    }

    private void processBatch(List<ImportClientRowDto> rows, boolean dryRun, ImportClientResultDto result, Map<String, PppoePackage> packagesByName) {
        BatchContext context = loadBatchContext(rows, packagesByName);
        List<ValidatedImportRow> validRows = new ArrayList<>();

        for (ImportClientRowDto row : rows) {
            List<String> errors = validateRow(row, context);
            if (!errors.isEmpty()) {
                result.addError(row.getRowNumber(), String.join("; ", errors));
                continue;
            }
            validRows.add(toValidatedRow(row, context));
        }

        if (validRows.isEmpty()) {
            return;
        }

        if (dryRun) {
            validRows.forEach(row -> result.addSuccess());
            return;
        }

        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        List<RadiusProvision> provisions = transactionTemplate.execute(status -> saveBatch(validRows));
        if (provisions == null) {
            return;
        }

        List<RadiusUserService.RadiusUserBatchRequest> pppoeBatch = new ArrayList<>();
        List<HotspotRadiusService.HotspotRadiusBatchRequest> hotspotBatch = new ArrayList<>();

        for (RadiusProvision provision : provisions) {
            if (provision.shouldProvision()) {
                if (PPPOE.equals(provision.connection())) {
                    pppoeBatch.add(new RadiusUserService.RadiusUserBatchRequest(
                            provision.username(),
                            provision.password(),
                            provision.rateLimit(),
                            provision.expiryDate()
                    ));
                } else if (HOTSPOT.equals(provision.connection())) {
                    hotspotBatch.add(new HotspotRadiusService.HotspotRadiusBatchRequest(
                            provision.username(),  // voucherCode
                            provision.rateLimit(), // rateLimit
                            provision.expiryDate(),// expiryDate
                            1,                     // concurrentUserLimit
                            null,                  // macAddress
                            null                   // phoneNumber
                    ));
                }
            }
            result.addSuccess();
        }

        if (!pppoeBatch.isEmpty()) {
            radiusUserService.createUsersBatch(pppoeBatch);
        }
        if (!hotspotBatch.isEmpty()) {
            hotspotRadiusService.createHotspotUsersBatch(hotspotBatch);
        }
    }

    private BatchContext loadBatchContext(List<ImportClientRowDto> rows, Map<String, PppoePackage> packagesByName) {
        Set<String> usernames = rows.stream()
                .map(ImportClientRowDto::getUsername)
                .filter(this::hasText)
                .collect(Collectors.toSet());
        Set<String> emails = rows.stream()
                .map(ImportClientRowDto::getEmail)
                .filter(this::hasText)
                .collect(Collectors.toSet());
        Set<String> phones = rows.stream()
                .map(ImportClientRowDto::getPhone)
                .filter(this::hasText)
                .collect(Collectors.toSet());
        Set<String> nasValues = rows.stream()
                .map(ImportClientRowDto::getNas)
                .filter(this::hasText)
                .collect(Collectors.toSet());

        Map<String, CustomerUser> usersByUsername = mapByLowercase(
                usernames.isEmpty() ? List.of() : customerUserRepository.findByUsernameIn(usernames),
                CustomerUser::getUsername
        );
        Map<String, CustomerUser> usersByEmail = mapByLowercase(
                emails.isEmpty() ? List.of() : customerUserRepository.findByEmailIn(emails),
                CustomerUser::getEmail
        );
        Map<String, CustomerUser> usersByPhone = mapByKey(
                phones.isEmpty() ? List.of() : customerUserRepository.findByPhoneNumberIn(phones),
                CustomerUser::getPhoneNumber
        );
        Map<String, NetworkDevice> devicesByIp = mapByKey(
                nasValues.isEmpty() ? List.of() : ownRouters(networkDeviceRepository.findByIpAddressIn(new ArrayList<>(nasValues))),
                NetworkDevice::getIpAddress
        );
        Map<String, NetworkDevice> devicesByName = mapByLowercase(
                nasValues.isEmpty() ? List.of() : ownRouters(networkDeviceRepository.findByNameIn(new ArrayList<>(nasValues))),
                NetworkDevice::getName
        );
        Set<Long> existingUserIds = usersByUsername.values().stream()
                .map(CustomerUser::getIdxno)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, Subscriber> subscribersByUserId = existingUserIds.isEmpty()
                ? new HashMap<>()
                : subscriberRepository.findByUserIdxnoIn(existingUserIds).stream()
                .collect(Collectors.toMap(Subscriber::getUserIdxno, Function.identity(), (left, right) -> left));
        Map<String, PppoeAccount> pppoeAccountsByUsername = usernames.isEmpty()
                ? new HashMap<>()
                : mapByLowercase(pppoeAccountRepository.findByUsernameIn(usernames), PppoeAccount::getUsername);

        return new BatchContext(usersByUsername, usersByEmail, usersByPhone, packagesByName, devicesByIp, devicesByName, subscribersByUserId, pppoeAccountsByUsername);
    }

    /** Only the importing company's routers can serve imported customers. */
    private List<NetworkDevice> ownRouters(List<NetworkDevice> devices) {
        return devices.stream().filter(device -> inImportCompany(device.getCompanyId())).toList();
    }

    private List<String> validateRow(ImportClientRowDto row, BatchContext context) {
        List<String> errors = new ArrayList<>();
        CustomerUser existingUser = context.usersByUsername().get(lower(row.getUsername()));
        // A username held in another company is simply taken: the row must never update that account.
        if (existingUser != null && !inImportCompany(existingUser.getCompanyId())) {
            errors.add("Username is already taken: " + row.getUsername());
        }

        if (hasText(row.getEmail())) {
            CustomerUser userWithEmail = context.usersByEmail().get(lower(row.getEmail()));
            if (userWithEmail != null && isDifferentUser(existingUser, userWithEmail)) {
                errors.add("Email already belongs to another customer");
            }
        }

        if (hasText(row.getPhone())) {
            CustomerUser userWithPhone = context.usersByPhone().get(row.getPhone());
            if (userWithPhone != null && isDifferentUser(existingUser, userWithPhone)) {
                errors.add("Phone already belongs to another customer");
            }
        }

        if (hasText(row.getPackageName()) && !context.packagesByName().containsKey(lower(row.getPackageName()))) {
            errors.add("Package does not exist: " + row.getPackageName());
        }

        if (hasText(row.getNas()) && resolveDevice(row, context).isEmpty()) {
            errors.add("NAS does not match a network device name or IP address: " + row.getNas());
        }
        if (PPPOE.equals(row.getConnection()) && context.pppoeAccountsByUsername().containsKey(lower(row.getUsername()))) {
            errors.add("PPPoE account already exists: " + row.getUsername());
        }

        return errors;
    }

    private ValidatedImportRow toValidatedRow(ImportClientRowDto row, BatchContext context) {
        CustomerUser existingUser = context.usersByUsername().get(lower(row.getUsername()));
        Subscriber existingSubscriber = existingUser == null ? null : context.subscribersByUserId().get(existingUser.getIdxno());
        PppoePackage pppoePackage = hasText(row.getPackageName()) ? context.packagesByName().get(lower(row.getPackageName())) : null;
        NetworkDevice networkDevice = resolveDevice(row, context).orElse(null);
        return new ValidatedImportRow(row, existingUser, existingSubscriber, pppoePackage, networkDevice);
    }

    private List<RadiusProvision> saveBatch(List<ValidatedImportRow> rows) {
        UserPrincipal currentUser = SecurityUtils.getCurrentUser();
        String stationId = currentUser != null ? currentUser.getStationId() : null;
        String companyId = importCompany();
        List<CustomerUser> usersToSave = new ArrayList<>();
        Map<ImportClientRowDto, String> generatedPasswords = new java.util.concurrent.ConcurrentHashMap<>();
        Map<ImportClientRowDto, String> encodedPasswords = new java.util.concurrent.ConcurrentHashMap<>();

        List<ValidatedImportRow> newUsers = rows.stream()
                .filter(r -> r.user() == null)
                .toList();

        if (!newUsers.isEmpty()) {
            newUsers.parallelStream().forEach(row -> {
                String plainPassword = generatePassword();
                String encodedPassword = passwordEncoder.encode(plainPassword);
                generatedPasswords.put(row.row(), plainPassword);
                encodedPasswords.put(row.row(), encodedPassword);
            });
        }

        for (ValidatedImportRow row : rows) {
            CustomerUser user = row.user();
            if (user == null) {
                String plainPassword = generatedPasswords.get(row.row());
                String encodedPassword = encodedPasswords.get(row.row());
                user = CustomerUser.builder()
                        .username(row.row().getUsername())
                        .userid(PPPOE.equals(row.row().getConnection()) ? UUID.randomUUID().toString() : generateUserId())
                        .password(encodedPassword)
                        .role(DEFAULT_ROLE)
                        .firstname(resolveRequired(row.row().getFirstName(), DEFAULT_FIRST_NAME))
                        .otherName(row.row().getLastName())
                        .email(row.row().getEmail())
                        .phoneNumber(row.row().getPhone())
                        .isActive(row.row().getActive() == null || Boolean.TRUE.equals(row.row().getActive()))
                        .stationId(stationId)
                        .companyId(companyId)
                        .build();
            } else {
                applyUserUpdates(user, row.row());
            }
            usersToSave.add(user);
            row.setUser(user);
        }

        customerUserRepository.saveAll(usersToSave);

        List<Subscriber> subscribersToSave = new ArrayList<>();
        List<PppoeAccount> pppoeAccountsToSave = new ArrayList<>();
        List<PppoeSubscription> pppoeSubscriptionsToSave = new ArrayList<>();
        for (ValidatedImportRow row : rows) {
            Subscriber subscriber = row.subscriber();
            if (subscriber == null) {
                subscriber = Subscriber.builder()
                        .userIdxno(row.user().getIdxno())
                        .acno(resolveRequired(row.row().getAccountNumber(), row.row().getUsername()))
                        .ip(DEFAULT_IP)
                        .packageName(resolvePackageName(row))
                        .custtype(row.row().getConnection())
                        .isSubActive(row.row().getActive() == null || Boolean.TRUE.equals(row.row().getActive()))
                        .lastActiveDate(row.row().getLastOnline())
                        .expiryDate(row.row().getExpiry())
                        .accesspoint(resolveAccessPoint(row))
                        .stationId(stationId)
                        .companyId(companyId)
                        .build();
            } else {
                applySubscriberUpdates(subscriber, row);
            }
            subscribersToSave.add(subscriber);

            if (PPPOE.equals(row.row().getConnection())) {
                UUID customerId = resolvePppoeCustomerId(row.user());
                PppoeAccount account = PppoeAccount.builder()
                        .customerId(customerId)
                        .customerIdxno(row.user().getIdxno())
                        .username(row.row().getUsername())
                        .passwordHash(row.user().getPassword())
                        .networkDeviceId(row.networkDevice() != null ? row.networkDevice().getId() : null)
                        .routerIp(resolveRouterIp(row))
                        .physicalLocation(resolveRequired(row.networkDevice() != null ? row.networkDevice().getLocation() : null, "Imported"))
                        .status(row.row().getActive() == null || Boolean.TRUE.equals(row.row().getActive())
                                ? PppoeAccountStatus.ACTIVE
                                : PppoeAccountStatus.SUSPENDED)
                        .isActive(row.row().getActive() == null || Boolean.TRUE.equals(row.row().getActive()))
                        .stationId(parseStationIdToLong(stationId))
                        .companyId(companyId)
                        .build();
                pppoeAccountsToSave.add(account);
                if (row.pppoePackage() != null) {
                    LocalDate startDate = LocalDate.now();
                    int durationDays = row.pppoePackage().getDurationDays() != null && row.pppoePackage().getDurationDays() > 0
                            ? row.pppoePackage().getDurationDays()
                            : 30;
                    LocalDate expiryDate = row.row().getExpiry() != null ? row.row().getExpiry().toLocalDate() : startDate.plusDays(durationDays);
                    pppoeSubscriptionsToSave.add(PppoeSubscription.builder()
                            .customerId(customerId)
                            .customerIdxno(row.user().getIdxno())
                            .account(account)
                            .packageId(row.pppoePackage().getId())
                            .startDate(startDate)
                            .expiryDate(expiryDate)
                            .status(Boolean.FALSE.equals(row.row().getActive()) ? PppoeSubscriptionStatus.SUSPENDED : PppoeSubscriptionStatus.ACTIVE)
                            .isActive(row.row().getActive() == null || Boolean.TRUE.equals(row.row().getActive()))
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
                        row.row().getConnection(),
                        row.row().getUsername(),
                        generatedPasswords.get(row.row()),
                        resolveRateLimit(row),
                        row.row().getExpiry(),
                        shouldProvisionRadius(row, generatedPasswords)
                ))
                .toList();
    }

    private void applyUserUpdates(CustomerUser user, ImportClientRowDto row) {
        if (hasText(row.getFirstName())) {
            user.setFirstname(row.getFirstName());
        }
        if (hasText(row.getLastName())) {
            user.setOtherName(row.getLastName());
        }
        if (hasText(row.getEmail())) {
            user.setEmail(row.getEmail());
        }
        if (hasText(row.getPhone())) {
            user.setPhoneNumber(row.getPhone());
        }
        if (row.getActive() != null) {
            user.setIsActive(row.getActive());
        }
    }

    private void applySubscriberUpdates(Subscriber subscriber, ValidatedImportRow row) {
        if (hasText(row.row().getAccountNumber())) {
            subscriber.setAcno(row.row().getAccountNumber());
        }
        if (hasText(row.row().getPackageName())) {
            subscriber.setPackageName(row.row().getPackageName());
        }
        subscriber.setCusttype(row.row().getConnection());
        if (row.row().getActive() != null) {
            subscriber.setIsSubActive(row.row().getActive());
        }
        if (row.row().getLastOnline() != null) {
            subscriber.setLastActiveDate(row.row().getLastOnline());
        }
        if (row.row().getExpiry() != null) {
            subscriber.setExpiryDate(row.row().getExpiry());
        }
        if (hasText(row.row().getNas())) {
            subscriber.setAccesspoint(resolveAccessPoint(row));
        }
        if (!hasText(subscriber.getIp())) {
            subscriber.setIp(DEFAULT_IP);
        }
        if (!hasText(subscriber.getPackageName())) {
            subscriber.setPackageName(DEFAULT_PACKAGE);
        }
        if (!hasText(subscriber.getAcno())) {
            subscriber.setAcno(row.row().getUsername());
        }
    }

    private void provisionRadius(RadiusProvision provision) {
        if (PPPOE.equals(provision.connection())) {
            radiusUserService.createUser(
                    provision.username(),
                    provision.password(),
                    provision.rateLimit(),
                    provision.expiryDate()
            );
            return;
        }

        hotspotRadiusService.createHotspotUser(
                provision.username(),
                provision.rateLimit(),
                provision.expiryDate(),
                1
        );
    }

    private boolean shouldProvisionRadius(ValidatedImportRow row, Map<ImportClientRowDto, String> generatedPasswords) {
        if (HOTSPOT.equals(row.row().getConnection())) {
            return true;
        }
        return PPPOE.equals(row.row().getConnection())
                && hasText(generatedPasswords.get(row.row()))
                && (row.row().getActive() == null || Boolean.TRUE.equals(row.row().getActive()));
    }

    private String resolvePackageName(ValidatedImportRow row) {
        return resolveRequired(row.row().getPackageName(), DEFAULT_PACKAGE);
    }

    private String resolveRateLimit(ValidatedImportRow row) {
        if (row.pppoePackage() != null && hasText(row.pppoePackage().getMikrotikRateLimit())) {
            return row.pppoePackage().getMikrotikRateLimit();
        }
        return row.row().getPackageName();
    }

    private String resolveAccessPoint(ValidatedImportRow row) {
        if (row.networkDevice() == null) {
            return row.row().getNas();
        }
        return hasText(row.networkDevice().getName()) ? row.networkDevice().getName() : row.networkDevice().getIpAddress();
    }

    private UUID resolvePppoeCustomerId(CustomerUser user) {
        try {
            return UUID.fromString(user.getUserid());
        } catch (Exception ignored) {
            UUID customerId = UUID.randomUUID();
            user.setUserid(customerId.toString());
            return customerId;
        }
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

    private Optional<NetworkDevice> resolveDevice(ImportClientRowDto row, BatchContext context) {
        if (!hasText(row.getNas())) {
            return Optional.empty();
        }
        NetworkDevice byIp = context.devicesByIp().get(row.getNas());
        if (byIp != null) {
            return Optional.of(byIp);
        }
        return Optional.ofNullable(context.devicesByName().get(lower(row.getNas())));
    }

    private boolean isDifferentUser(CustomerUser existingUser, CustomerUser matchedUser) {
        return existingUser == null || !Objects.equals(existingUser.getIdxno(), matchedUser.getIdxno());
    }

    private LocalDateTime parseDateTime(String value, String field, List<String> errors) {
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
            return OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
        }

        try {
            return LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE).atStartOfDay();
        } catch (DateTimeParseException ignored) {
        }

        errors.add(field + " has invalid date format");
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

    private String lower(String value) {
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

    private record BatchContext(
            Map<String, CustomerUser> usersByUsername,
            Map<String, CustomerUser> usersByEmail,
            Map<String, CustomerUser> usersByPhone,
            Map<String, PppoePackage> packagesByName,
            Map<String, NetworkDevice> devicesByIp,
            Map<String, NetworkDevice> devicesByName,
            Map<Long, Subscriber> subscribersByUserId,
            Map<String, PppoeAccount> pppoeAccountsByUsername) {
    }

    private record RadiusProvision(
            String connection,
            String username,
            String password,
            String rateLimit,
            LocalDateTime expiryDate,
            boolean shouldProvision) {
    }

    private static class ValidatedImportRow {
        private final ImportClientRowDto row;
        private CustomerUser user;
        private final Subscriber subscriber;
        private final PppoePackage pppoePackage;
        private final NetworkDevice networkDevice;

        private ValidatedImportRow(ImportClientRowDto row,
                                   CustomerUser user,
                                   Subscriber subscriber,
                                   PppoePackage pppoePackage,
                                   NetworkDevice networkDevice) {
            this.row = row;
            this.user = user;
            this.subscriber = subscriber;
            this.pppoePackage = pppoePackage;
            this.networkDevice = networkDevice;
        }

        private ImportClientRowDto row() {
            return row;
        }

        private CustomerUser user() {
            return user;
        }

        private void setUser(CustomerUser user) {
            this.user = user;
        }

        private Subscriber subscriber() {
            return subscriber;
        }

        private PppoePackage pppoePackage() {
            return pppoePackage;
        }

        private NetworkDevice networkDevice() {
            return networkDevice;
        }
    }
}
