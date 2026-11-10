package com.ikonex.ibs_api.customer.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ikonex.ibs_api.common.constants.AppConstants;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.CustomerRequest;
import com.ikonex.ibs_api.customer.dto.CustomerResponse;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.repository.CustomerListSpecs;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class CustomerService {
    private static final java.time.ZoneId EAT_ZONE = java.time.ZoneId.of("Africa/Nairobi");

    private final CustomerUserRepository customerUserRepository;
    private final SubscriberRepository subscriberRepository;
    private final PasswordEncoder passwordEncoder;
    private final RadiusUserService radiusUserService;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;
    private final com.ikonex.ibs_api.customer.repository.PppoeAccountRepository pppoeAccountRepository;
    private final com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final com.ikonex.ibs_api.customer.repository.PppoePackageRepository pppoePackageRepository;
    private final com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository networkDeviceRepository;
    private final SubscriptionService subscriptionService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    private final MikrotikService mikrotikService;
    private final PppoeAccountNumbers pppoeAccountNumbers;

 
    /**
     * Creates a PPPoE customer: the login, the subscriber record and the RADIUS user.
     * <p>
     * Package and duration are optional. Without a duration the customer is created with
     * no service period: the RADIUS user exists (so the password is kept) but is refused
     * until the first renewal, which sets the expiry and lifts the refusal.
     * <p>
     * With a serving router ({@code networkDeviceId}) the customer also gets a PPPoE account,
     * which is what the package, M-Pesa payment and expiry engine works on: the account waits
     * as SUSPENDED until its first package is assigned, a payment renews and reconnects it,
     * and the expiry job suspends it again.
     */
    @Transactional
    public CustomerResponse create(CustomerRequest request) {

        if (!hasText(request.getUsername()))
            throw new ApiException("Username is required", HttpStatus.BAD_REQUEST);
        if (!hasText(request.getPassword()))
            throw new ApiException("Password is required", HttpStatus.BAD_REQUEST);
        if (!hasText(request.getFirstname()))
            throw new ApiException("First name is required", HttpStatus.BAD_REQUEST);
        if (!hasText(request.getAcno()))
            throw new ApiException("House number is required", HttpStatus.BAD_REQUEST);

        String username = request.getUsername().trim();
        // Email and phone are unique: an empty value is stored as "none", never as "".
        String email = blankToNull(request.getEmail());
        String phoneNumber = blankToNull(request.getPhoneNumber());

        if (customerUserRepository.existsByUsername(username))
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        if (email != null && customerUserRepository.existsByEmail(email))
            throw new ApiException("Email already exists", HttpStatus.CONFLICT);
        if (phoneNumber != null && customerUserRepository.existsByPhoneNumber(phoneNumber))
            throw new ApiException("Phone number already exists", HttpStatus.CONFLICT);

        String stationId = request.getStationId() != null ? request.getStationId() : (com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser() != null ? com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser().getStationId() : null);
        // Tenancy R1: a customer always belongs to one existing company (see CompanyAssignment).
        String companyId = companyAssignment.resolveForNewRecord(request.getCompanyId());

        com.ikonex.ibs_api.networkdevice.entity.NetworkDevice router =
                resolveServingRouter(request.getNetworkDeviceId(), companyId);
        if (router != null) {
            username = requirePppoeUsername(username);
            requirePppoeUsernameFree(username, null, null);
        }

        CustomerUser user = CustomerUser.builder()
                .username(username)
                // the PPPoE engine identifies a customer by a UUID
                .userid(router != null ? UUID.randomUUID().toString() : generateUserId())
                .password(passwordEncoder.encode(request.getPassword()))
                .firstname(request.getFirstname().trim())
                .otherName(request.getLname())
                .email(email)
                .phoneNumber(phoneNumber)
                .role(AppConstants.CUSTOMER_ROLE_CODE)
                .isActive(request.getIsActive() == null || request.getIsActive())
                .canLogin(request.getCanLogin() == null || request.getCanLogin())
                .stationId(stationId)
                .companyId(companyId)
                .build();

        customerUserRepository.save(user);

        boolean hasServicePeriod = request.getDuration() != null && request.getDuration() > 0
                && hasText(request.getUnit());
        LocalDateTime expiryDate = hasServicePeriod
                ? calculateExpiry(request.getDuration(), request.getUnit())
                : null;
        String packageName = blankToNull(request.getPackageName());

        Subscriber sub = Subscriber.builder()
                .acno(request.getAcno().trim())
                // the column is NOT NULL: "no package yet" is stored as an empty value
                .packageName(packageName != null ? packageName : "")
                .custtype("pppoe")
                .expiryDate(expiryDate)
                .isSubActive(hasServicePeriod)
                .userIdxno(user.getIdxno())
                .stationId(stationId)
                .companyId(companyId)
                .build();

        subscriberRepository.save(sub);

        radiusUserService.createUser(
                user.getUsername(),
                request.getPassword(),
                // a PPPoE customer's speed limit comes from the package assigned later, never
                // from a package name (MikroTik cannot read "Bronze Package" as a limit)
                router != null ? null : packageName,
                expiryDate
        );
        if (!hasServicePeriod) {
            // no paid period yet: keep the password in RADIUS but refuse the connection
            radiusUserService.disableUser(user.getUsername());
        }

        if (router != null) {
            String routerIp = hasText(router.getVpnIp()) ? router.getVpnIp() : router.getIpAddress();
            var pppoeAccount = com.ikonex.ibs_api.customer.entity.PppoeAccount.builder()
                    .customerId(UUID.fromString(user.getUserid()))
                    .customerIdxno(user.getIdxno())
                    .username(user.getUsername())
                    .passwordHash(user.getPassword())
                    .networkDeviceId(router.getId())
                    .routerIp(routerIp.trim())
                    .physicalLocation(request.getAcno().trim())
                    // waits for its first package (SubscriptionService.assignPackage)
                    .status(com.ikonex.ibs_api.customer.enums.PppoeAccountStatus.SUSPENDED)
                    .isActive(false)
                    .stationId(parseStationId(stationId))
                    .companyId(companyId)
                    .build();
            // the number the customer pays the paybill to and renews with (e.g. BDK0069)
            pppoeAccountNumbers.assign(pppoeAccount);
            pppoeAccountRepository.save(pppoeAccount);
        }

        return toResponse(user, sub);
    }

    /**
     * Rewriting the RADIUS password clears every check row, including the refusal put on a
     * customer who has never been renewed. Put it back so a password change grants nothing.
     */
    private void refuseUntilFirstRenewal(CustomerUser user) {
        var accounts = pppoeAccountRepository.findByCustomerIdxno(user.getIdxno());
        if (!accounts.isEmpty()) {
            // keep the PPPoE account's own password in step, and its suspension in force
            accounts.forEach(account -> account.setPasswordHash(user.getPassword()));
            pppoeAccountRepository.saveAll(accounts);
            if (accounts.stream().anyMatch(a -> a.getStatus() != com.ikonex.ibs_api.customer.enums.PppoeAccountStatus.ACTIVE)) {
                radiusUserService.disableUser(user.getUsername());
            }
            return;
        }
        subscriberRepository.findByUserIdxno(user.getIdxno())
                .filter(sub -> sub.getExpiryDate() == null)
                .ifPresent(sub -> radiusUserService.disableUser(user.getUsername()));
    }

    /**
     * For a customer with a PPPoE account, package, expiry and subscription state come from
     * the subscription engine (what RADIUS and payments act on), not from the legacy
     * subscriber row. Only customers whose id is a UUID can have such an account.
     */
    private void applyPppoeState(CustomerUser u, CustomerResponse.CustomerResponseBuilder builder) {
        if (!mayHavePppoeAccount(u)) {
            return;
        }
        var accounts = pppoeAccountRepository.findByCustomerIdxno(u.getIdxno());
        if (accounts.isEmpty()) {
            return;
        }
        var account = accounts.get(0);
        var subscription = currentSubscription(account.getCustomerId()).orElse(null);
        String packageName = subscription == null ? "" : pppoePackageRepository.findById(subscription.getPackageId())
                .map(com.ikonex.ibs_api.customer.entity.PppoePackage::getName).orElse("");
        applyPppoeState(builder, new PppoeState(account, subscription, packageName,
                lastSeenOnline(List.of(account.getUsername())).get(account.getUsername())));
    }

    /** PPPoE account, its current subscription, that subscription's package name and when the account was last online. */
    private record PppoeState(com.ikonex.ibs_api.customer.entity.PppoeAccount account,
                              com.ikonex.ibs_api.customer.entity.PppoeSubscription subscription,
                              String packageName,
                              LocalDateTime lastActive) {
    }

    /**
     * Last time the router reported each login online: the latest start, interim update or stop
     * of its RADIUS sessions. Logins never seen are absent.
     */
    private Map<String, LocalDateTime> lastSeenOnline(List<String> usernames) {
        if (usernames.isEmpty()) {
            return Map.of();
        }
        Map<String, LocalDateTime> out = new java.util.HashMap<>();
        jdbcTemplate.query(connection -> {
            var statement = connection.prepareStatement("""
                    SELECT username, MAX(GREATEST(acctstarttime, acctupdatetime, acctstoptime)) AS last_seen
                      FROM radacct
                     WHERE username = ANY (?)
                     GROUP BY username
                    """);
            statement.setArray(1, connection.createArrayOf("text", usernames.toArray()));
            return statement;
        }, rs -> {
            java.sql.Timestamp seen = rs.getTimestamp("last_seen");
            if (seen != null) {
                out.put(rs.getString("username"), seen.toLocalDateTime());
            }
        });
        return out;
    }

    private static boolean mayHavePppoeAccount(CustomerUser u) {
        return u.getIdxno() != null && u.getUserid() != null && u.getUserid().length() == 36;
    }

    private static void applyPppoeState(CustomerResponse.CustomerResponseBuilder builder, PppoeState state) {
        var account = state.account();
        builder.customerId(account.getCustomerId().toString())
                .pppoeAccountStatus(account.getStatus() != null ? account.getStatus().name() : null)
                .custtype("pppoe")
                .accountNumber(account.getAccountNumber())
                .lastActiveDate(state.lastActive());
        var subscription = state.subscription();
        if (subscription == null) {
            builder.packageName("").startDate(null).expiryDate(null).isSubActive(false);
            return;
        }
        builder.packageName(state.packageName())
                .startDate(subscription.getStartDate() != null ? subscription.getStartDate().atStartOfDay() : null)
                .expiryDate(subscription.getExpiryDate() != null ? subscription.getExpiryDate().atStartOfDay() : null)
                .isSubActive(subscription.getStatus() == com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus.ACTIVE);
    }

    /**
     * PPPoE state for a whole page of customers in three queries (accounts, subscriptions, package
     * names), with the same choices as the one-customer lookup: the first account listed, and its
     * latest subscription that is not cancelled.
     */
    private Map<Long, PppoeState> pppoeStates(List<CustomerUser> users) {
        List<Long> ids = users.stream().filter(CustomerService::mayHavePppoeAccount).map(CustomerUser::getIdxno).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, com.ikonex.ibs_api.customer.entity.PppoeAccount> accountOf = new java.util.LinkedHashMap<>();
        for (var account : pppoeAccountRepository.findByCustomerIdxnoIn(ids)) {
            accountOf.putIfAbsent(account.getCustomerIdxno(), account);
        }
        if (accountOf.isEmpty()) {
            return Map.of();
        }
        var latest = java.util.Comparator.comparing(
                com.ikonex.ibs_api.customer.entity.PppoeSubscription::getCreatedAt,
                java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()));
        Map<UUID, com.ikonex.ibs_api.customer.entity.PppoeSubscription> currentOf = new java.util.HashMap<>();
        for (var sub : pppoeSubscriptionRepository.findByCustomerIdIn(
                accountOf.values().stream().map(com.ikonex.ibs_api.customer.entity.PppoeAccount::getCustomerId).distinct().toList())) {
            if (sub.getStatus() == com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus.CANCELLED) {
                continue;
            }
            currentOf.merge(sub.getCustomerId(), sub, (a, b) -> latest.compare(b, a) > 0 ? b : a);
        }
        Map<UUID, String> packageNames = new java.util.HashMap<>();
        pppoePackageRepository.findAllById(currentOf.values().stream()
                        .map(com.ikonex.ibs_api.customer.entity.PppoeSubscription::getPackageId)
                        .filter(java.util.Objects::nonNull).distinct().toList())
                .forEach(p -> packageNames.put(p.getId(), p.getName()));
        Map<String, LocalDateTime> lastSeen = lastSeenOnline(accountOf.values().stream()
                .map(com.ikonex.ibs_api.customer.entity.PppoeAccount::getUsername).distinct().toList());
        Map<Long, PppoeState> out = new java.util.HashMap<>();
        accountOf.forEach((idxno, account) -> {
            var subscription = currentOf.get(account.getCustomerId());
            String packageName = subscription == null ? "" : packageNames.getOrDefault(subscription.getPackageId(), "");
            out.put(idxno, new PppoeState(account, subscription, packageName, lastSeen.get(account.getUsername())));
        });
        return out;
    }

    /** The MikroTik router a new PPPoE account is served by: active and of the customer's company. */
    private com.ikonex.ibs_api.networkdevice.entity.NetworkDevice resolveServingRouter(Long networkDeviceId, String companyId) {
        if (networkDeviceId == null) {
            return null;
        }
        var device = networkDeviceRepository.findById(networkDeviceId)
                .orElseThrow(() -> new ApiException("Router not found", HttpStatus.NOT_FOUND));
        if (hasText(device.getCompanyId())
                && !companyId.equals(companyAssignment.canonicalCode(device.getCompanyId()))) {
            // another company's router is answered like a missing one
            throw new ApiException("Router not found", HttpStatus.NOT_FOUND);
        }
        if (!"MIKROTIK".equalsIgnoreCase(device.getDeviceType())) {
            throw new ApiException("A PPPoE customer must be served by a MikroTik router", HttpStatus.BAD_REQUEST);
        }
        if (!Boolean.TRUE.equals(device.getActive())) {
            throw new ApiException("The selected router is inactive", HttpStatus.BAD_REQUEST);
        }
        if (!hasText(device.getVpnIp()) && !hasText(device.getIpAddress())) {
            throw new ApiException("The selected router has no address", HttpStatus.BAD_REQUEST);
        }
        return device;
    }

    private static Long parseStationId(String stationId) {
        try {
            return hasText(stationId) ? Long.parseLong(stationId.trim()) : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** Latest subscription of a PPPoE account that has not been cancelled. */
    private java.util.Optional<com.ikonex.ibs_api.customer.entity.PppoeSubscription> currentSubscription(UUID customerId) {
        return pppoeSubscriptionRepository.findByCustomerId(customerId).stream()
                .filter(s -> s.getStatus() != com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus.CANCELLED)
                .max(java.util.Comparator.comparing(
                        com.ikonex.ibs_api.customer.entity.PppoeSubscription::getCreatedAt,
                        java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String blankToNull(String value) {
        return hasText(value) ? value.trim() : null;
    }

    
    @Transactional
    public CustomerResponse renew(Long userIdxno, Integer duration, String unit) {

        CustomerUser user = findUserOrThrow(userIdxno);

        // A customer with a PPPoE account is renewed by the subscription engine, for one period
        // of their package (the same path an M-Pesa payment takes); duration and unit do not apply.
        var accounts = pppoeAccountRepository.findByCustomerIdxno(userIdxno);
        if (!accounts.isEmpty()) {
            UUID customerId = accounts.get(0).getCustomerId();
            if (currentSubscription(customerId).isEmpty()) {
                throw new ApiException("Assign a package to this customer before renewing.", HttpStatus.BAD_REQUEST);
            }
            subscriptionService.renewOrReactivateSubscription(customerId);
            return toResponse(user, subscriberRepository.findByUserIdxno(userIdxno).orElse(null));
        }

        Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno).orElseThrow(() -> new ApiException("Subscriber not found", HttpStatus.NOT_FOUND));

        LocalDateTime now = LocalDateTime.now(EAT_ZONE);
        LocalDateTime existingExpiry = sub.getExpiryDate();
        LocalDateTime baseDate = existingExpiry != null && existingExpiry.isAfter(now) ? existingExpiry : now;
        LocalDateTime newExpiry = calculateExpiry(baseDate, duration, unit);
        sub.setExpiryDate(newExpiry);
        sub.setIsSubActive(true);

        subscriberRepository.save(sub);

        // re-creating the RADIUS user also lifts the refusal set for a customer created
        // without a service period
        radiusUserService.createUser(
                user.getUsername(),
                null,
                blankToNull(sub.getPackageName()),
                newExpiry
        );
        org.slf4j.LoggerFactory.getLogger(CustomerService.class)
                .info("Legacy subscriber renewal anchored for userIdxno={} baseExpiry={} newExpiry={}", userIdxno, baseDate, newExpiry);

        return toResponse(user, sub);
    }

 
    @Transactional
    public CustomerResponse toggleActive(Long userIdxno) {

        CustomerUser user = findUserOrThrow(userIdxno);
        user.setIsActive(!user.getIsActive());

        customerUserRepository.save(user);

        Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno).orElse(null);

        return toResponse(user, sub);
    }

    /**
     * One page of customers (staff and investors share the users table), scoped by the single
     * data-scope rule: platform admin -> all or the selected company; company admin -> company;
     * station staff -> station; no company -> nothing. Newest first. Subscriber rows and PPPoE
     * state are read for the whole page at once, not per row.
     */
    public Page<CustomerResponse> getAll(int page, int size, Boolean isActive, String custtype, String search) {
        Pageable pageable = PageRequest.of(page, size,
                org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "idxno"));
        SecurityUtils.DataScope scope = SecurityUtils.currentDataScope();
        if (scope.level() == SecurityUtils.ScopeLevel.NONE) {
            log.warn("[SECURITY] Customer list denied for user '{}' — no company scope.",
                    SecurityUtils.getCurrentUsername());
            return Page.empty(pageable);
        }
        Page<CustomerUser> usersPage = customerUserRepository.findAll(CustomerListSpecs.listing(
                AppConstants.CUSTOMER_ROLE_CODE, scope, isActive, custtype, search), pageable);
        List<CustomerUser> users = usersPage.getContent();
        if (users.isEmpty()) {
            return usersPage.map(u -> toResponse(u, null));
        }
        Map<Long, Subscriber> subscriberOf = new java.util.HashMap<>();
        subscriberRepository.findByUserIdxnoIn(users.stream().map(CustomerUser::getIdxno).toList())
                .forEach(s -> subscriberOf.putIfAbsent(s.getUserIdxno(), s));
        Map<Long, PppoeState> pppoe = pppoeStates(users);
        return usersPage.map(u -> toResponse(u, subscriberOf.get(u.getIdxno()), pppoe.get(u.getIdxno())));
    }

    public CustomerResponse getById(Long id) {
        CustomerUser u = findUserOrThrow(id);
        Subscriber s = subscriberRepository.findByUserIdxno(id).orElse(null);
        return toResponse(u, s);
    }

   
    @Transactional
    public void delete(Long id) {
        CustomerUser user = findUserOrThrow(id);
        if (!AppConstants.CUSTOMER_ROLE_CODE.equals(user.getRole())) {
            throw new ApiException("Only customer accounts can be deleted here. Staff and investor accounts are "
                    + "managed under System Users.", HttpStatus.CONFLICT);
        }
        // A PPPoE login outlives nothing it belongs to: a customer still holding paid time is not
        // deleted (deactivate, or change the username if that is the reason); otherwise the
        // account and its RADIUS login go with the customer, so the router stops letting them in.
        var accounts = pppoeAccountRepository.findByCustomerIdxno(id);
        if (!accounts.isEmpty()) {
            LocalDate today = LocalDate.now(EAT_ZONE);
            var running = pppoeSubscriptionRepository.findByAccountIdInAndStatusAndExpiryDateGreaterThan(
                    accounts.stream().map(com.ikonex.ibs_api.customer.entity.PppoeAccount::getId).toList(),
                    com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus.ACTIVE, today);
            if (!running.isEmpty()) {
                LocalDate until = running.stream().map(com.ikonex.ibs_api.customer.entity.PppoeSubscription::getExpiryDate)
                        .max(LocalDate::compareTo).orElse(today);
                throw new ApiException("This customer has a running PPPoE subscription until " + until
                        + ". Deactivate the customer instead, or change their PPPoE username if that is why "
                        + "you are deleting them.", HttpStatus.CONFLICT);
            }
        }
        try {
            for (var account : accounts) {
                radiusUserService.deleteLogin(account.getUsername());
                pppoeAccountRepository.delete(account);
            }
            if (!accounts.isEmpty()) {
                radiusUserService.deleteLogin(user.getUsername());
            }
            subscriberRepository.findByUserIdxno(id).ifPresent(subscriberRepository::delete);
            customerUserRepository.delete(user);
            customerUserRepository.flush();
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            log.warn("Customer {} not deleted, still referenced: {}", id, e.getMostSpecificCause().getMessage());
            throw new ApiException("This customer has linked records (tickets, expenses, equipment or history) "
                    + "and cannot be deleted. Deactivate the customer instead.", HttpStatus.CONFLICT);
        }
        // the login is gone; drop a session still open on the router (best effort)
        accounts.forEach(this::disconnectBestEffort);
    }

    private void disconnectBestEffort(com.ikonex.ibs_api.customer.entity.PppoeAccount account) {
        try {
            mikrotikService.disconnectUser(account);
        } catch (RuntimeException ex) {
            log.warn("PPPoE session of {} not dropped on router {}; its login is removed, so it ends at the next sign-in: {}",
                    account.getUsername(), account.getRouterIp(), ex.getMessage());
        }
    }

    

    private CustomerUser findUserOrThrow(Long id) {
        CustomerUser user = customerUserRepository.findById(id)
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        assertCustomerScopeAccess(user);
        return user;
    }

    /**
     * Track 2 (L2) — authorize-on-use against the effective company scope.
     *
     * SYSADMIN/ADMIN/01/02 bypass (historical global convention). Roles 03–05
     * must own the customer: effective company is the SYSADMIN-selected
     * {@link TenantContext} code when present, otherwise the JWT company scope;
     * if a station claim exists it must match too.
     */
    private void assertCustomerScopeAccess(CustomerUser customer) {
        if (SecurityUtils.isPlatformAdmin()) {
            return;
        }
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        if (principal == null) {
            throw new ApiException("Not authenticated.", HttpStatus.FORBIDDEN);
        }
        String effectiveCompany = TenantContext.getCompanyCode();
        if (effectiveCompany == null || effectiveCompany.isBlank()) {
            effectiveCompany = principal.getCompanyId();
        }
        if (effectiveCompany == null || !effectiveCompany.equalsIgnoreCase(customer.getCompanyId())) {
            log.warn("[SECURITY] Cross-tenant access attempt on customer {} by user '{}'.",
                    customer.getIdxno(), principal.getUsername());
            throw new ApiException("Access denied: customer is not in your company scope", HttpStatus.FORBIDDEN);
        }
        if (SecurityUtils.currentDataScope().level() == SecurityUtils.ScopeLevel.STATION
                && customer.getStationId() != null
                && !principal.getStationId().equalsIgnoreCase(customer.getStationId())) {
            log.warn("[SECURITY] Cross-station access attempt on customer {} by user '{}'.",
                    customer.getIdxno(), principal.getUsername());
            throw new ApiException("Access denied: customer does not belong to your station", HttpStatus.FORBIDDEN);
        }
    }

    private String generateUserId() {
        return "U-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    /**
     * Anchors to EAT now and is intended for new customer creation only.
     * Renewal and duration updates must call calculateExpiry(baseDate, duration, unit) to avoid stealing active days.
     */
    @Deprecated
    private LocalDateTime calculateExpiry(Integer duration, String unit) {
        return calculateExpiry(LocalDateTime.now(EAT_ZONE), duration, unit);
    }

    private LocalDateTime calculateExpiry(LocalDateTime baseDate, Integer duration, String unit) {
        switch (unit.toUpperCase()) {
            case "MINUTES": return baseDate.plusMinutes(duration);
            case "HOURS": return baseDate.plusHours(duration);
            case "DAYS": return baseDate.plusDays(duration);
            case "WEEKS": return baseDate.plusWeeks(duration);
            case "MONTHS": return baseDate.plusMonths(duration);
            default: throw new ApiException("Invalid unit", HttpStatus.BAD_REQUEST);
        }
    }

    private CustomerResponse toResponse(CustomerUser u, Subscriber s) {
        return toResponse(u, s, null, true);
    }

    /** With PPPoE state already read for a whole page (null when the customer has none). */
    private CustomerResponse toResponse(CustomerUser u, Subscriber s, PppoeState pppoe) {
        return toResponse(u, s, pppoe, false);
    }

    private CustomerResponse toResponse(CustomerUser u, Subscriber s, PppoeState pppoe, boolean lookUpPppoe) {

        CustomerResponse.CustomerResponseBuilder builder = CustomerResponse.builder()
                .userIdxno(u.getIdxno())
                .username(u.getUsername())
                .firstname(u.getFirstname())
                .lname(u.getOtherName())
                .fullName(u.getFullName())
                .email(u.getEmail())
                .phoneNumber(u.getPhoneNumber())
                .role(u.getRole())
                .isActive(u.getIsActive())
                .canLogin(u.getCanLogin() == null || u.getCanLogin())
                .createdAt(u.getCreatedAt())
                .stationId(u.getStationId())
                .companyId(u.getCompanyId());

        if (s != null) {
            builder
                    .subscriberIdxno(s.getIdxno())
                    .acno(s.getAcno())
                    .packageName(s.getPackageName())
                    .custtype(s.getCusttype())
                    .isSubActive(s.getIsSubActive())
                    .expiryDate(s.getExpiryDate());
        }

        if (lookUpPppoe) {
            applyPppoeState(u, builder);
        } else if (pppoe != null) {
            applyPppoeState(builder, pppoe);
        }

        return builder.build();
    }
    
    

 @Transactional
 public CustomerResponse update(Long userIdxno, CustomerRequest request) {

     CustomerUser user = findUserOrThrow(userIdxno);
     // A PPPoE customer's username and password are their router's login: they change together
     // with the account and every RADIUS entry, and the package's settings stay in place.
     var pppoeAccounts = pppoeAccountRepository.findByCustomerIdxno(userIdxno);
     boolean pppoe = !pppoeAccounts.isEmpty();
     if (pppoe && request.getDuration() != null && request.getUnit() != null) {
         throw new ApiException("A PPPoE customer's time comes from their package: assign a package or renew instead.",
                 HttpStatus.BAD_REQUEST);
     }

     if (!pppoe) {
         user.setUsername(request.getUsername());
     } else if (hasText(request.getUsername()) && !request.getUsername().trim().equals(user.getUsername())) {
         renamePppoeLogin(user, pppoeAccounts, request.getUsername());
     }
     user.setFirstname(request.getFirstname());
     user.setOtherName(request.getLname());
     // unique columns: an empty value is stored as "none", never as ""
     user.setEmail(blankToNull(request.getEmail()));
     user.setPhoneNumber(blankToNull(request.getPhoneNumber()));
     user.setIsActive(Boolean.TRUE.equals(request.getIsActive()));

     if (request.getPassword() != null && !request.getPassword().isBlank()) {
         if (pppoe) {
             changePppoePassword(user, pppoeAccounts, request.getPassword());
         } else {
             user.setPassword(passwordEncoder.encode(request.getPassword()));
             radiusUserService.createUser(
                     request.getUsername(),
                     request.getPassword(),
                     null,
                     null
             );
         }
         refuseUntilFirstRenewal(user);
     }

     customerUserRepository.save(user);

      Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno)
              .orElse(Subscriber.builder().userIdxno(userIdxno).build());

      if (request.getStationId() != null) {
          user.setStationId(request.getStationId());
          sub.setStationId(request.getStationId());
      }
      if (request.getCompanyId() != null) {
          user.setCompanyId(request.getCompanyId());
          sub.setCompanyId(request.getCompanyId());
      }

      if (hasText(request.getAcno())) {
          sub.setAcno(request.getAcno().trim());
      }
      // the package column is NOT NULL: keep what is stored when the request names none
      if (hasText(request.getPackageName())) {
          sub.setPackageName(request.getPackageName().trim());
      } else if (sub.getPackageName() == null) {
          sub.setPackageName("");
      }
      sub.setCusttype("pppoe");
      sub.setIsSubActive(Boolean.TRUE.equals(request.getIsSubActive()));

     if (request.getDuration() != null && request.getUnit() != null) {

         LocalDateTime now = LocalDateTime.now(EAT_ZONE);
         LocalDateTime existingExpiry = sub.getExpiryDate();
         LocalDateTime baseDate = existingExpiry != null && existingExpiry.isAfter(now) ? existingExpiry : now;
         LocalDateTime newExpiry = calculateExpiry(
                 baseDate,
                 request.getDuration(),
                 request.getUnit()
         );

         sub.setExpiryDate(newExpiry);

         radiusUserService.createUser(
                 user.getUsername(),
                 request.getPassword(),
                 request.getPackageName(),
                 newExpiry
         );
         org.slf4j.LoggerFactory.getLogger(CustomerService.class)
                 .info("Legacy subscriber duration update anchored for userIdxno={} baseExpiry={} newExpiry={}", userIdxno, baseDate, newExpiry);
     }

     Subscriber savedSub = subscriberRepository.save(sub);

     return toResponse(user, savedSub);
 }
 

	@Transactional
	public void changePassword(Long userIdxno, String newPassword) {
	
	  if (newPassword == null || newPassword.isBlank()) {
	      throw new ApiException("New password cannot be empty", HttpStatus.BAD_REQUEST);
	  }
	
	  CustomerUser user = findUserOrThrow(userIdxno);
	  var pppoeAccounts = pppoeAccountRepository.findByCustomerIdxno(userIdxno);

	  if (!pppoeAccounts.isEmpty()) {
	      // only the password entries change: the package's speed limit and expiry stay
	      changePppoePassword(user, pppoeAccounts, newPassword);
	      customerUserRepository.save(user);
	      refuseUntilFirstRenewal(user);
	      return;
	  }

	  user.setPassword(passwordEncoder.encode(newPassword));
	  customerUserRepository.save(user);

	  radiusUserService.createUser(
	          user.getUsername(),
	          newPassword,
	          null,
	          null
	  );
	  refuseUntilFirstRenewal(user);
	 }

    /**
     * Changes a PPPoE customer's username to the one their router dials. The customer, the
     * account and every RADIUS entry (password, package settings, refusal) move together.
     * The customer's router must dial the new name from now on.
     */
    @Transactional
    /** A customer's PPPoE login as their router dials it. */
    public record PppoeCredentials(String username, String password) {}

    /**
     * The PPPoE username and current password of a customer, for staff helping them set up
     * their router. Read from RADIUS, which holds the only readable copy of the password; the
     * caller must be allowed to act on the customer (company and station scope).
     */
    @Transactional(readOnly = true)
    public PppoeCredentials revealPppoeCredentials(Long userIdxno) {
        CustomerUser user = findUserOrThrow(userIdxno);
        var accounts = pppoeAccountRepository.findByCustomerIdxno(userIdxno);
        String login = accounts.isEmpty() ? user.getUsername() : accounts.get(0).getUsername();
        String password = radiusUserService.findCleartextPassword(login);
        if (password == null) {
            throw new ApiException("No password is on record for this login. Set a new one with Change Password.",
                    HttpStatus.NOT_FOUND);
        }
        return new PppoeCredentials(login, password);
    }

    public CustomerResponse changePppoeUsername(Long userIdxno, String requested) {
        CustomerUser user = findUserOrThrow(userIdxno);
        var accounts = pppoeAccountRepository.findByCustomerIdxno(userIdxno);
        if (accounts.isEmpty()) {
            throw new ApiException("This customer has no PPPoE account.", HttpStatus.CONFLICT);
        }
        renamePppoeLogin(user, accounts, requested);
        customerUserRepository.save(user);
        return toResponse(user, subscriberRepository.findByUserIdxno(userIdxno).orElse(null));
    }

    /**
     * A PPPoE username is taken as the customer's router dials it: letters, digits, spaces and
     * {@code @ . _ - : /} (what FreeRADIUS matches without escaping), at most 64 characters.
     * Only the ends are trimmed.
     */
    private static final java.util.regex.Pattern PPPOE_USERNAME = java.util.regex.Pattern.compile("[A-Za-z0-9 @._:/-]{1,64}");

    private String requirePppoeUsername(String requested) {
        String username = requested == null ? "" : requested.trim();
        if (!PPPOE_USERNAME.matcher(username).matches()) {
            throw new ApiException("A PPPoE username may hold letters, numbers, spaces and @ . _ - : / (up to 64 characters).",
                    HttpStatus.BAD_REQUEST);
        }
        return username;
    }

    /**
     * Refuses a username another customer, PPPoE account or RADIUS login already uses; names
     * that differ only in capitals count as the same. {@code ownLogin} is the caller's current
     * name, so a change of capitals alone is allowed. Other companies' rows are hidden by row
     * security; an exact duplicate there is still refused by the unique keys.
     */
    private void requirePppoeUsernameFree(String username, Long ownUserIdxno, String ownLogin) {
        String lower = username.toLowerCase(java.util.Locale.ROOT);
        boolean ownName = ownLogin != null && ownLogin.toLowerCase(java.util.Locale.ROOT).equals(lower);
        boolean takenByCustomer = customerUserRepository.findAnyByUsernameLowerIn(List.of(lower)).stream()
                .anyMatch(u -> !u.getIdxno().equals(ownUserIdxno));
        if (takenByCustomer || (!ownName && !pppoeAccountRepository.findUsernamesLowerIn(List.of(lower)).isEmpty())) {
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        }
        if (!ownName && radiusUserService.loginExists(username)) {
            throw new ApiException("That name is already a sign-in in RADIUS (a voucher, a device or another login).",
                    HttpStatus.CONFLICT);
        }
    }

    private void renamePppoeLogin(CustomerUser user,
                                  List<com.ikonex.ibs_api.customer.entity.PppoeAccount> accounts,
                                  String requested) {
        if (accounts.size() != 1) {
            throw new ApiException("This customer has more than one PPPoE account; their username cannot be changed here.",
                    HttpStatus.CONFLICT);
        }
        String username = requirePppoeUsername(requested);
        var account = accounts.get(0);
        String from = account.getUsername();
        if (username.equals(from) && username.equals(user.getUsername())) {
            return;
        }
        requirePppoeUsernameFree(username, user.getIdxno(), from);
        user.setUsername(username);
        account.setUsername(username);
        pppoeAccountRepository.save(account);
        radiusUserService.renameLogin(from, username);
        log.info("PPPoE username of customer {} changed from '{}' to '{}'", user.getIdxno(), from, username);
    }

    private void changePppoePassword(CustomerUser user,
                                     List<com.ikonex.ibs_api.customer.entity.PppoeAccount> accounts,
                                     String password) {
        user.setPassword(passwordEncoder.encode(password));
        for (var account : accounts) {
            account.setPasswordHash(user.getPassword());
            radiusUserService.replacePassword(account.getUsername(), password);
        }
        pppoeAccountRepository.saveAll(accounts);
    }
}
