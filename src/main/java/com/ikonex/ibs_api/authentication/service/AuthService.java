package com.ikonex.ibs_api.authentication.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.ikonex.ibs_api.authentication.dto.AdminResetPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.AccountTypeRequest;
import com.ikonex.ibs_api.authentication.dto.AccountTypeResponse;
import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.dto.RegisterRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordRequest;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import com.ikonex.ibs_api.systemsetup.RoleCodes;
import com.ikonex.ibs_api.common.exception.CodedApiException;

import lombok.RequiredArgsConstructor;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final CustomerUserRepository userRepository;
    private final ApiUserRepository apiUserRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil; 
    private final CustomerRepository customerRepository;
    private final CompanyRepository companyRepository;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;
    private final com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository roleAssignableRepository;
    private final com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository investorAgreementRepository;
    private final com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository routerOwnershipHistoryRepository;
    private final SignInCodeService signInCode;
    private static final int MAX_FAILED_LOGIN_ATTEMPTS = 5;

    /** Welcome email to new accounts; absent in unit tests that build this service by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.notification.staffalerts.StaffAlertService staffAlerts;

    public AuthResponse register(RegisterRequest request) {

        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw new ApiException("Authentication required", HttpStatus.FORBIDDEN);
        }
        if (!SecurityUtils.isSystemOrAdmin()) {
            throw new ApiException("Only system or admin users can register users", HttpStatus.FORBIDDEN);
        }

        String role = RoleCodes.normalize(request.getRole()).orElseThrow(() ->
                new ApiException("Invalid role code: " + request.getRole(), HttpStatus.BAD_REQUEST));
        if ("05".equals(role)) throw new CodedApiException("ROLE_ELEVATION_FORBIDDEN",
                "Customer accounts must be created through customer management", HttpStatus.FORBIDDEN);
        request.setRole(role);

        if (!roleAssignableRepository.isAssignable(caller.getRole(), request.getRole())) {
            throw new CodedApiException("ROLE_ELEVATION_FORBIDDEN", "Cannot register a user with an equal or higher role", HttpStatus.FORBIDDEN);
        }

        if (!SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(caller.getRole())) {
            String upperRole = request.getRole();
            if (SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(upperRole) || "01".equals(upperRole)) {
                throw new CodedApiException("ROLE_ELEVATION_FORBIDDEN", "Cannot register a user with an equal or higher role", HttpStatus.FORBIDDEN);
            }
        }
        // R-17 + tenancy R1: every staff/customer account belongs to exactly one existing
        // company. Non-sysadmins always create in their own company; a SYSADMIN must choose
        // one. Investors are global parties: the company link is optional for a SYSADMIN.
        boolean sysadminCaller = SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(caller.getRole());
        boolean investorRole = "INVESTOR".equalsIgnoreCase(request.getRole())
                || SecurityUtils.ROLE_INVESTOR.equals(request.getRole());
        if (investorRole && sysadminCaller) {
            if (request.getCompanyId() != null && !request.getCompanyId().isBlank()) {
                request.setCompanyId(companyAssignment.canonicalCode(request.getCompanyId()));
            }
        } else {
            try {
                request.setCompanyId(companyAssignment.resolveForNewRecord(request.getCompanyId()));
            } catch (ApiException ex) {
                if (ex.getStatus() == HttpStatus.FORBIDDEN) {
                    throw new CodedApiException("CROSS_COMPANY_FORBIDDEN", "Cannot register a user in another company", HttpStatus.FORBIDDEN);
                }
                throw ex;
            }
        }
        if (!sysadminCaller && request.getStationId() == null) {
            request.setStationId(caller.getStationId());
        }

        java.util.UUID investorId = resolveInvestorLinkage(investorRole, request.getInvestorId());

        if (!roleRepository.existsByRoleCode(request.getRole())) {
            throw new ApiException("Invalid role code: " + request.getRole(), HttpStatus.BAD_REQUEST);
        }

        if (userRepository.existsByUsername(request.getUsername())) {
            throw new CodedApiException("USERNAME_ALREADY_EXISTS", "Username already exists", HttpStatus.CONFLICT);
        }

        if (request.getEmail() != null && userRepository.existsByEmail(request.getEmail())) {
            throw new CodedApiException("EMAIL_ALREADY_EXISTS", "Email already exists", HttpStatus.CONFLICT);
        }
  
        if (request.getPhoneNumber() != null && userRepository.existsByPhoneNumber(request.getPhoneNumber())) {
            throw new CodedApiException("PHONE_ALREADY_EXISTS", "Phone number already exists", HttpStatus.CONFLICT);
        }

        CustomerUser user = CustomerUser.builder()
                .username(request.getUsername())
                .userid(generateUserId())
                .password(passwordEncoder.encode(request.getPassword()))
                .role(request.getRole())
                .firstname(request.getFname())
                .middleName(request.getMiddleName())
                .otherName(request.getOtherName())
                .email(request.getEmail())
                .phoneNumber(request.getPhoneNumber())
                .isActive(true)
                .stationId(request.getStationId())
                .companyId(request.getCompanyId())
                .investorId(investorId)
                .build();

        userRepository.save(user);
        if (staffAlerts != null) {
            staffAlerts.welcome(user.getIdxno(), user.getUsername(), user.getFirstname(), user.getEmail(),
                    user.getCompanyId(), roleRepository.findByRoleCode(user.getRole()).map(r -> r.getName()).orElse(null));
        }

        return AuthResponse.builder()
               .username(user.getUsername())
                .role(user.getRole())
                .build();
    }

    public AuthResponse login(LoginRequest request) {
        CustomerUser user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() ->
                        new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED));

        if (Boolean.TRUE.equals(user.getAccountLocked())) {
            throw new ApiException("Account locked. Contact administrator.", HttpStatus.FORBIDDEN);
        }
        // the sign-in page names an organisation: an account of another company is answered
        // exactly like a wrong password, so the answer does not reveal where the account lives
        if (request.getOrganisation() != null && !request.getOrganisation().isBlank()
                && user.getCompanyId() != null
                && !user.getCompanyId().trim().equalsIgnoreCase(request.getOrganisation().trim())) {
            throw new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED);
        }

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            int attempts = user.getFailedLoginAttempts() == null ? 1 : user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);
            if (attempts >= MAX_FAILED_LOGIN_ATTEMPTS) {
                user.setAccountLocked(true);
            }
            userRepository.save(user);
            throw new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED);
        }

        requireMaySignIn(user);

        user.setFailedLoginAttempts(0);
        userRepository.save(user);

        if (isStaff(user)) {
            if (signInCode.requiredForStaff()) {
                signInCode.issue(user.getEmail());
                return AuthResponse.builder()
                        .username(user.getUsername())
                        .role(user.getRole())
                        .codeRequired(true)
                        .build();
            }
            if (signInCode.deliveryCheckForStaff()) {
                signInCode.checkDelivery(user.getUsername(), user.getEmail());
            }
        }
        return session(user);
    }

    static final String DEACTIVATED_MESSAGE =
            "This account has been deactivated. Contact your service provider or administrator to have it turned back on.";

    /**
     * The same rule the sign-in look-up uses (LoginIdentity): an account signs in unless it is
     * switched off or not allowed to sign in. A value left empty counts as allowed. Said only
     * after the password was right, so it does not reveal whether an account exists.
     */
    private void requireMaySignIn(CustomerUser user) {
        if (Boolean.FALSE.equals(user.getIsactive()) || Boolean.FALSE.equals(user.getCanLogin())) {
            throw new ApiException(DEACTIVATED_MESSAGE, HttpStatus.FORBIDDEN);
        }
        // a retired company's accounts no longer sign in (owner, 2026-11-11)
        if (user.getCompanyId() != null && !user.getCompanyId().isBlank()
                && companyRepository.findByCode(user.getCompanyId().trim())
                        .map(company -> Boolean.FALSE.equals(company.getIsActive())).orElse(false)) {
            throw new ApiException(COMPANY_CLOSED_MESSAGE, HttpStatus.FORBIDDEN);
        }
    }

    static final String COMPANY_CLOSED_MESSAGE =
            "This organisation's account has been closed. Contact your service provider.";

    /** Second step for staff when sign-in codes are on. Wrong codes are counted, so they are not rolled back. */
    @org.springframework.transaction.annotation.Transactional(noRollbackFor = ApiException.class)
    public AuthResponse verifySignInCode(String username, String code) {
        CustomerUser user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ApiException("No sign-in code is waiting. Sign in again.", HttpStatus.UNAUTHORIZED));
        if (Boolean.TRUE.equals(user.getAccountLocked())) {
            throw new ApiException("Account locked. Contact administrator.", HttpStatus.FORBIDDEN);
        }
        requireMaySignIn(user);
        signInCode.verify(user.getEmail(), code);
        return session(user);
    }

    private AuthResponse session(CustomerUser user) {
        user.setLastLoginAt(java.time.LocalDateTime.now());
        userRepository.save(user);
        return AuthResponse.builder()
                .username(user.getUsername())
                .role(user.getRole())
                .token(jwtUtil.generateToken(buildUserPrincipal(user)))
                .build();
    }

    /** Company admin, management and finance. Investors (04) and customers (05) stay on password only. */
    private static boolean isStaff(CustomerUser user) {
        return java.util.Set.of("01", "02", "03").contains(
                com.ikonex.ibs_api.systemsetup.RoleCodes.normalizeOrOriginal(user.getRole()));
    }

    /**
     * OQ-V4: only the INVESTOR role carries an investor party link, and the party must
     * already exist (in an agreement or a router-ownership row).
     */
    private UUID resolveInvestorLinkage(boolean investorRole, UUID requestedInvestorId) {
        if (!investorRole) {
            if (requestedInvestorId != null) {
                throw new CodedApiException("ROLE_ELEVATION_FORBIDDEN",
                        "Investor linkage only applies to the INVESTOR role", HttpStatus.FORBIDDEN);
            }
            return null;
        }
        if (requestedInvestorId == null) {
            throw new ApiException("investorId is required when creating an INVESTOR user", HttpStatus.BAD_REQUEST);
        }
        if (!investorAgreementRepository.existsByInvestorId(requestedInvestorId)
                && !routerOwnershipHistoryRepository.existsByInvestorId(requestedInvestorId)) {
            throw new CodedApiException("ENTITY_NOT_FOUND", "Investor not found", HttpStatus.NOT_FOUND);
        }
        return requestedInvestorId;
    }

    private String generateUserId() {
        return "U" + System.currentTimeMillis();
    }

    private String resolveCompanyCode(String companyId) {
        if (companyId == null) return null;
        try {
            UUID uuid = UUID.fromString(companyId);
            return companyRepository.findById(uuid)
                .map(Company::getCode)
                .orElse(companyId);
        } catch (IllegalArgumentException e) {
            return companyId;
        }
    }

    private UserPrincipal buildUserPrincipal(CustomerUser user) {
        String companyScope = resolveCompanyCode(user.getCompanyId());
        return UserPrincipal.builder()
            .username(user.getUsername())
            .role(user.getRole())
            .stationId(user.getStationId())
            .companyId(companyScope)
            .companyScope(companyScope)
            .investorScope(user.getInvestorId())
            .regionScope(user.getRegionId())
            .build();
    }

    private UserPrincipal buildUserPrincipal(Customer customer) {
        String companyScope = resolveCompanyCode(customer.getCompanyId());
        return UserPrincipal.builder()
            .username(customer.getUsername())
            .role(customer.getRole())
            .stationId(customer.getStationId())
            .companyId(companyScope)
            .companyScope(companyScope)
            .investorScope(null)
            .regionScope(null)
            .build();
    }

    public AuthResponse custLogin(LoginRequest request) {
        Customer customer = customerRepository.findByUsername(request.getUsername())
                .orElseThrow(() ->
                        new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED));

        if (!passwordEncoder.matches(request.getPassword(), customer.getPassword())) {
            throw new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED);
        }

        if (!Boolean.TRUE.equals(customer.getIsActive())) {
            throw new ApiException("Account is inactive", HttpStatus.FORBIDDEN);
        }

        if (!Boolean.TRUE.equals(customer.getCanLogin())) {
            throw new ApiException("Login not permitted for this account", HttpStatus.FORBIDDEN);
        }

        if (!Boolean.TRUE.equals(customer.getIsSubActive())) {
            throw new ApiException("Subscription is inactive, please renew", HttpStatus.FORBIDDEN);
        }

        UserPrincipal userPrincipal = buildUserPrincipal(customer);
        String token = jwtUtil.generateToken(userPrincipal);

        return AuthResponse.builder()           
                .token(token)
                .build();
    }

    public void resetPassword(ResetPasswordRequest request) {

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ApiException("New password and confirm password do not match",
                    HttpStatus.BAD_REQUEST);
        }

        CustomerUser user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new ApiException("User not found", HttpStatus.NOT_FOUND));
    
        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPassword())) {
            throw new ApiException("Current password is incorrect", HttpStatus.BAD_REQUEST);
        }
       
        if (passwordEncoder.matches(request.getNewPassword(), user.getPassword())) {
            throw new ApiException("New password must be different from current password",
                    HttpStatus.BAD_REQUEST);
        }

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);
    }

    public void adminResetPassword(Long idxno, AdminResetPasswordRequest request) {

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ApiException("Passwords do not match", HttpStatus.BAD_REQUEST);
        }

        CustomerUser user = userRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("User not found", HttpStatus.NOT_FOUND));

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);
    }

    public void resetCustomerPassword(ResetPasswordRequest request) {

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ApiException("Passwords do not match", HttpStatus.BAD_REQUEST);
        }

        Customer customer = customerRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));

        if (!passwordEncoder.matches(request.getCurrentPassword(), customer.getPassword())) {
            throw new ApiException("Current password is incorrect", HttpStatus.BAD_REQUEST);
        }

        if (passwordEncoder.matches(request.getNewPassword(), customer.getPassword())) {
            throw new ApiException("New password must be different from current password",
                    HttpStatus.BAD_REQUEST);
        }

        customer.setPassword(passwordEncoder.encode(request.getNewPassword()));
        customerRepository.save(customer);
    }

    public void adminResetCustomerPassword(Long idxno, AdminResetPasswordRequest request) {

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ApiException("Passwords do not match", HttpStatus.BAD_REQUEST);
        }

        Customer customer = customerRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));

        customer.setPassword(passwordEncoder.encode(request.getNewPassword()));
        customerRepository.save(customer);
    }

    public AccountTypeResponse determineAccountType(AccountTypeRequest request) {
        if (request.getUsername() == null || request.getPassword() == null
                || request.getUsername().isBlank() || request.getPassword().isBlank()) {
            return new AccountTypeResponse("INVALID");
        }

        String username = request.getUsername();
        String password = request.getPassword();

        java.util.Optional<ApiUser> apiUserOpt = apiUserRepository.findByUsername(username);
        java.util.Optional<CustomerUser> customerUserOpt = userRepository.findByUsername(username);

        if (apiUserOpt.isPresent()) {
            ApiUser apiUser = apiUserOpt.get();
            if (passwordEncoder.matches(password, apiUser.getLoginpassword())) {
                return new AccountTypeResponse("SYSADMIN");
            }
            return new AccountTypeResponse("INVALID");
        }

        if (customerUserOpt.isPresent()) {
            CustomerUser customerUser = customerUserOpt.get();
            if (passwordEncoder.matches(password, customerUser.getPassword())) {
                // an investor's login that belongs to no company signs in without naming an organisation
                boolean companyLessInvestor = "04".equals(com.ikonex.ibs_api.systemsetup.RoleCodes.normalizeOrOriginal(customerUser.getRole()))
                        && (customerUser.getCompanyId() == null || customerUser.getCompanyId().isBlank());
                return new AccountTypeResponse(companyLessInvestor ? "INVESTOR" : "CUSTOMER");
            }
            return new AccountTypeResponse("INVALID");
        }

        return new AccountTypeResponse("INVALID");
    }
}
