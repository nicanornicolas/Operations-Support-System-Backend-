package com.ikonex.ibs_api.authentication.controller;

import org.springframework.http.HttpStatus;
import java.util.Date;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.dto.AccountTypeRequest;
import com.ikonex.ibs_api.authentication.dto.AccountTypeResponse;
import com.ikonex.ibs_api.authentication.dto.ForgotPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordWithOtpRequest;
import com.ikonex.ibs_api.authentication.dto.SysAdminLoginRequest;
import com.ikonex.ibs_api.authentication.dto.SysAdminOtpVerifyRequest;
import com.ikonex.ibs_api.authentication.dto.StepUpVerifyRequest;
import com.ikonex.ibs_api.authentication.dto.StepUpVerifyResponse;
import com.ikonex.ibs_api.authentication.dto.BootstrapSysAdminRequest;
import com.ikonex.ibs_api.authentication.dto.CreateSysAdminRequest;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.authentication.service.OtpService;
import com.ikonex.ibs_api.authentication.service.SysAdminAuthService;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.jwt.service.JwtBlacklistService;
import com.ikonex.ibs_api.security.stepup.StepUpAuthService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestParam;

@com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Sign-in, session and administrator account actions belong to no company")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final OtpService otpService;
    private final com.ikonex.ibs_api.authentication.service.AccountRecoveryService accountRecoveryService;
    private final AuditLogService auditLogService;
    private final SysAdminAuthService sysAdminAuthService;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final JwtBlacklistService jwtBlacklistService;
    private final ApiUserRepository apiUserRepository;
    private final CustomerUserRepository customerUserRepository;
    private final CompanyRepository companyRepository;
    private final StepUpAuthService stepUpAuthService;
    private final com.ikonex.ibs_api.platform.tenancy.AccountCompanyLookup accountCompany;
    private final com.ikonex.ibs_api.platform.identity.LoginIdentity loginIdentity;

    @Operation(summary = "User Login", security = {})
    @PostMapping("/userlogin")
    @PublicEndpoint("POST /api/v1/auth/userlogin — sign-in")
    public ResponseEntity<ApiResponse<AuthResponse>> login(
            @RequestHeader(value = "X-Forwarded-For", required = false) String forwardedFor,
            @RequestHeader(value = "User-Agent", required = false) String userAgent,
            @RequestBody LoginRequest request) {
        request.setUsername(loginIdentity.toUsername(request.getUsername()));
        String ipAddress = forwardedFor != null && !forwardedFor.isBlank() ? forwardedFor.split(",")[0].trim(): "unknown";
        
        return accountCompany.runForAccount(accountCompany.byUsername(request.getUsername()), "auth:login",
                () -> login(request, ipAddress, userAgent));
    }

    private ResponseEntity<ApiResponse<AuthResponse>> login(LoginRequest request, String ipAddress, String userAgent)
    {
        String username = request.getUsername() == null ? "" : request.getUsername().trim();
        ApiUser sysAdminAccount = username.isEmpty() ? null : apiUserRepository.findByUsername(username).orElse(null);
        boolean platformAdmin = sysAdminAccount != null
                && signsInAsPlatformAdmin(sysAdminAccount, username, request.getPassword());
        String kind = platformAdmin ? "platform administrator" : "user";
        try {
            AuthResponse response;
            if (platformAdmin) {
                SysAdminLoginRequest sysAdmin = new SysAdminLoginRequest();
                sysAdmin.setUsername(username);
                sysAdmin.setPassword(request.getPassword());
                response = sysAdminAuthService.login(sysAdmin);
            } else {
                request.setUsername(username);
                response = authService.login(request);
            }

            auditLogService.log(
                    username,
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.LOGIN,
                    AuditModules.Action.LOGIN,
                    "The " + kind + " '" + username + "' " + (Boolean.TRUE.equals(response.getCodeRequired())
                            ? "entered the right password; sign-in code sent" : "logged in successfully")
                            + " from IP " + ipAddress + " using " + userAgent,
                    "/api/v1/auth/userlogin",
                    true
            );

            return ResponseFactory.success("Login successful", response);

        } catch (RuntimeException e) {
            auditLogService.log(
                    username,
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.LOGIN,
                    AuditModules.Action.LOGIN,
                    "Failed login attempt for " + kind + " '" + username + "' from IP " + ipAddress + " using " + userAgent + ": " + e.getMessage(),
                    "/api/v1/auth/userlogin",
                    true
            );
            return ResponseFactory.error(HttpStatus.UNAUTHORIZED, e.getMessage());
        }
    }

    /**
     * Which account a username names when old data has it both as a system administrator and as
     * a company account (for example "mogada"). The password decides: the system administrator
     * only when the password is that account's and not the company account's. In every other
     * case the company account signs in, as before the single sign-in, so a company admin is
     * never locked out by a system administrator with the same username.
     * <p>
     * A company account that cannot sign in (switched off, not allowed to sign in, or deleted)
     * never takes the sign-in from the system administrator: when the tenancy clean-up retired
     * the company-less copies of administrators, those copies kept the administrator's password
     * and would otherwise answer "account deactivated" to the real administrator.
     */
    private boolean signsInAsPlatformAdmin(ApiUser sysAdmin, String username, String password) {
        CustomerUser companyAccount = customerUserRepository.findByUsername(username).orElse(null);
        if (companyAccount == null || !canSignIn(companyAccount)) {
            return true;
        }
        if (password == null || password.isEmpty()) {
            return false;
        }
        boolean sysAdminPassword = sysAdmin.getLoginpassword() != null
                && passwordEncoder.matches(password, sysAdmin.getLoginpassword());
        boolean companyPassword = companyAccount.getPassword() != null
                && passwordEncoder.matches(password, companyAccount.getPassword());
        return sysAdminPassword && !companyPassword;
    }

    private static boolean canSignIn(CustomerUser account) {
        return account.getDeletedAt() == null
                && !Boolean.FALSE.equals(account.getIsactive())
                && !Boolean.FALSE.equals(account.getCanLogin());
    }

    @Operation(summary = "Sign-in, second step: the emailed sign-in code (only when auth.signin-code asks for one)", security = {})
    @PostMapping("/userlogin/verify")
    @PublicEndpoint("POST /api/v1/auth/userlogin/verify — sign-in, second step")
    public ResponseEntity<ApiResponse<AuthResponse>> verifySignInCode(
            @RequestHeader(value = "X-Forwarded-For", required = false) String forwardedFor,
            @RequestBody com.ikonex.ibs_api.authentication.dto.SignInCodeRequest request) {
        String ipAddress = forwardedFor != null && !forwardedFor.isBlank() ? forwardedFor.split(",")[0].trim() : "unknown";
        String typed = request.getUsername();
        boolean platformAdmin = codeIsForPlatformAdmin(request, typed);
        // an email or phone typed at sign-in resolves to the stored username; a name nobody
        // matches (or that two accounts share) stays as typed, as in the first step
        String username = loginIdentity.toUsername(typed);
        return accountCompany.runForAccount(accountCompany.byUsername(username), "auth:login-code", () -> {
            String kind = platformAdmin ? "platform administrator" : "user";
            try {
                AuthResponse response;
                if (platformAdmin) {
                    com.ikonex.ibs_api.authentication.dto.SysAdminOtpVerifyRequest sysAdmin =
                            new com.ikonex.ibs_api.authentication.dto.SysAdminOtpVerifyRequest();
                    sysAdmin.setUsername(username);
                    sysAdmin.setOtp(request.getCode());
                    response = sysAdminAuthService.verify(sysAdmin);
                } else {
                    response = authService.verifySignInCode(username, request.getCode());
                }
                auditLogService.log(username, AuditModules.AUTHENTICATION, AuditModules.Sub.LOGIN, AuditModules.Action.LOGIN,
                        "The " + kind + " '" + username + "' entered a valid sign-in code from IP " + ipAddress,
                        "/api/v1/auth/userlogin/verify", true);
                return ResponseFactory.success("Login successful", response);
            } catch (RuntimeException e) {
                auditLogService.log(username, AuditModules.AUTHENTICATION, AuditModules.Sub.LOGIN, AuditModules.Action.LOGIN,
                        "Sign-in code refused for " + kind + " '" + username + "' from IP " + ipAddress + ": " + e.getMessage(),
                        "/api/v1/auth/userlogin/verify", true);
                return ResponseFactory.error(HttpStatus.UNAUTHORIZED, e.getMessage());
            }
        });
    }

    /**
     * Whose code this is. The role the first step answered with decides when it is sent; without
     * it, the one account the identifier names. Anything unclear stays on the company-account
     * path, exactly as before this endpoint also served platform administrators.
     */
    private boolean codeIsForPlatformAdmin(com.ikonex.ibs_api.authentication.dto.SignInCodeRequest request, String typed) {
        if (request.getRole() != null && !request.getRole().isBlank()) {
            return SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(request.getRole().trim());
        }
        return loginIdentity.find(typed)
                .map(account -> account.kind() == com.ikonex.ibs_api.platform.identity.LoginIdentity.Kind.SYSADMIN)
                .orElse(false);
    }

    /* ---mogada commented this -  it requires two differntn login calls:
    private ResponseEntity<ApiResponse<AuthResponse>> login(LoginRequest request, String ipAddress, String userAgent) {
        try {
            AuthResponse response = authService.login(request);

            auditLogService.log(
                    request.getUsername(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.LOGIN,
                    AuditModules.Action.LOGIN,
                    "User '" + request.getUsername() + "' " + (Boolean.TRUE.equals(response.getCodeRequired())
                            ? "entered the right password; sign-in code sent" : "logged in successfully")
                            + " from IP " + ipAddress + " using " + userAgent,
                    "/api/v1/auth/userlogin",
                    true
            );

            return ResponseFactory.success("Login successful", response);

        } catch (RuntimeException e) {
            auditLogService.log(
                    request.getUsername(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.LOGIN,
                    AuditModules.Action.LOGIN,
                    "Failed login attempt for user '" + request.getUsername() + "' from IP " + ipAddress + " using " + userAgent + ": " + e.getMessage(),
                    "/api/v1/auth/userlogin",
                    true
            );
            return ResponseFactory.error(HttpStatus.UNAUTHORIZED, e.getMessage());
        }
    }
*/
    @Operation(summary = "Determine account type for automatic login routing", security = {})
    @PostMapping("/account-type")
    @PublicEndpoint("POST /api/v1/auth/account-type — sign-in: which kind of account")
    public ResponseEntity<ApiResponse<AccountTypeResponse>> accountType(@RequestBody AccountTypeRequest request) {
        AccountTypeResponse response = accountCompany.runForAccount(
                accountCompany.byUsername(request.getUsername()), "auth:account-type",
                () -> authService.determineAccountType(request));
        return ResponseFactory.success("Account type resolved", response);
    }

    /** The same answer whether or not an account uses the email. */
    static final String PASSWORD_RESET_ANSWER =
            "If an account uses this email address, a reset code has been sent to it. The code is valid for 10 minutes.";

    @PostMapping("/forgot-password")
    @PublicEndpoint("POST /api/v1/auth/forgot-password — password reset request")
    public ResponseEntity<ApiResponse<Void>> forgotPassword(@RequestBody ForgotPasswordRequest request) {
        return accountCompany.runForAccount(accountCompany.byEmail(request.getEmail()), "auth:forgot-password",
                () -> sendPasswordResetCode(request));
    }

    private ResponseEntity<ApiResponse<Void>> sendPasswordResetCode(ForgotPasswordRequest request) {
        try {
            if (!otpService.sendOtp(request)) {
                return ResponseFactory.success(PASSWORD_RESET_ANSWER, null);
            }

            auditLogService.log(
                    request.getEmail(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.CHANGE_PASSWORD,
                    AuditModules.Action.POST,
                    "OTP sent to '" + request.getEmail() + "' for password reset",
                    "/api/v1/auth/forgot-password",
                    true
            );

            return ResponseFactory.success(PASSWORD_RESET_ANSWER, null);

        } catch (RuntimeException e) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/reset-password")
    @PublicEndpoint("POST /api/v1/auth/reset-password — password reset")
    public ResponseEntity<ApiResponse<Void>> resetPassword(@RequestBody ResetPasswordWithOtpRequest request) {
        return accountCompany.runForAccount(accountCompany.byEmail(request.getEmail()), "auth:reset-password",
                () -> resetPasswordWithCode(request));
    }

    private ResponseEntity<ApiResponse<Void>> resetPasswordWithCode(ResetPasswordWithOtpRequest request) {
        try {
            otpService.resetPassword(request);

            auditLogService.log(
                    request.getEmail(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.CHANGE_PASSWORD,
                    AuditModules.Action.POST,
                    "Password reset successfully for '" + request.getEmail() + "'",
                    "/api/v1/auth/reset-password",
                    true
            );

            return ResponseFactory.success("Password reset successfully.", null);
        
        } catch (RuntimeException e) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/refresh-token")
    @PublicEndpoint("POST /api/v1/auth/refresh-token — token renewal for a signed-in account")
    @Operation(summary = "Refresh an active JWT token before expiration")
    public ResponseEntity<ApiResponse<Map<String, String>>> refreshToken(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, "Authorization Bearer header is required");
        }

        String token = authHeader.substring(7);
        if (jwtBlacklistService.isBlacklisted(token)) {
            return ResponseFactory.error(HttpStatus.UNAUTHORIZED, "Token has been revoked");
        }

        if (!jwtUtil.isTokenValid(token)) {
            return ResponseFactory.error(HttpStatus.UNAUTHORIZED, "Invalid or expired token");
        }

        String username = jwtUtil.extractUsername(token);
        String role = jwtUtil.extractRole(token);

        // R-13: re-derive the principal from the DATABASE, never from JWT claims.
        // A revoked/inactive/deleted user can no longer extend a token via refresh.
        UserPrincipal principal;
        if (SecurityUtils.ROLE_SYSADMIN.equals(role)) {
            ApiUser sysUser = apiUserRepository.findByUsername(username).orElse(null);
            if (sysUser == null || Boolean.TRUE.equals(sysUser.getLocked())) {
                return ResponseFactory.error(HttpStatus.UNAUTHORIZED, "Account is no longer active");
            }
            principal = UserPrincipal.builder()
                    .username(sysUser.getUsername())
                    .role(SecurityUtils.ROLE_SYSADMIN)
                    .build();
        } else {
            CustomerUser user = customerUserRepository.findByUsername(username).orElse(null);
            if (user == null) {
                return ResponseFactory.error(HttpStatus.UNAUTHORIZED, "Account no longer exists");
            }
            if (!Boolean.TRUE.equals(user.getIsactive())) {
                return ResponseFactory.error(HttpStatus.UNAUTHORIZED, "Account is inactive");
            }
            if (Boolean.TRUE.equals(user.getAccountLocked())) {
                return ResponseFactory.error(HttpStatus.UNAUTHORIZED, "Account is locked");
            }
            String companyScope = resolveCompanyCode(user.getCompanyId());
            principal = UserPrincipal.builder()
                    .username(user.getUsername())
                    .role(user.getRole())
                    .stationId(user.getStationId())
                    .companyId(companyScope)
                    .companyScope(companyScope)
                    .investorScope(user.getInvestorId())
                    .regionScope(user.getRegionId())
                    .build();
        }

        String newToken = jwtUtil.generateToken(principal);
        return ResponseFactory.success("Token refreshed successfully", Map.of("token", newToken));
    }

    private String resolveCompanyCode(String companyId) {
        if (companyId == null) {
            return null;
        }
        try {
            java.util.UUID uuid = java.util.UUID.fromString(companyId);
            return companyRepository.findById(uuid)
                    .map(Company::getCode)
                    .orElse(companyId);
        } catch (IllegalArgumentException e) {
            return companyId;
        }
    }

    @PostMapping("/logout")
    @PublicEndpoint("POST /api/v1/auth/logout — sign-out")
    @Operation(summary = "Revoke current JWT token and log out")
    public ResponseEntity<ApiResponse<String>> logout(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7);
            String username = jwtUtil.extractUsername(token);
            Date expiration = jwtUtil.extractExpiration(token);

            jwtBlacklistService.blacklistToken(token, username, expiration);
        }
        return ResponseFactory.success("Logged out successfully", "Token revoked");
    }

    @Operation(summary = "Change my own password while signed in", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/change-password")
    @PublicEndpoint("POST /api/v1/auth/change-password — any signed-in account changes its own password; the current password is checked")
    public ResponseEntity<ApiResponse<Void>> changeOwnPassword(
            @jakarta.validation.Valid @RequestBody com.ikonex.ibs_api.authentication.dto.ChangeOwnPasswordRequest request) {
        accountRecoveryService.changeOwnPassword(request.getCurrentPassword(), request.getNewPassword());
        return ResponseFactory.success("Password changed", null);
    }

    @Operation(summary = "Unlock a SYSADMIN account locked after repeated wrong passwords",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PreAuthorize("hasRole('SYSADMIN')")
    @PostMapping("/sysadmins/{username}/unlock")
    @RequiresPermission(menu = "SYSTEM_USERS", action = com.ikonex.ibs_api.security.permission.Action.EDIT)
    public ResponseEntity<ApiResponse<Void>> unlockSysAdmin(@org.springframework.web.bind.annotation.PathVariable String username) {
        accountRecoveryService.unlockSysAdmin(username);
        return ResponseFactory.success("System administrator unlocked", null);
    }

    @Operation(summary = "Set another SYSADMIN's password and unlock the account (forgotten password, no working email)",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PreAuthorize("hasRole('SYSADMIN')")
    @PostMapping("/sysadmins/{username}/reset-password")
    @RequiresPermission(menu = "SYSTEM_USERS", action = com.ikonex.ibs_api.security.permission.Action.EDIT)
    public ResponseEntity<ApiResponse<Void>> resetSysAdminPassword(
            @org.springframework.web.bind.annotation.PathVariable String username,
            @jakarta.validation.Valid @RequestBody com.ikonex.ibs_api.authentication.dto.ResetSysAdminPasswordRequest request) {
        accountRecoveryService.resetSysAdminPassword(username, request.getNewPassword());
        return ResponseFactory.success("System administrator password reset", null);
    }

    @Operation(summary = "Step-up re-authentication — verifies the password and issues a 10-minute step-up token",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/step-up/verify")
    @PublicEndpoint("POST /api/v1/auth/step-up/verify — re-entering the password before a sensitive action")
    public ResponseEntity<ApiResponse<StepUpVerifyResponse>> stepUpVerify(
            @RequestBody StepUpVerifyRequest request) {
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        if (principal == null) {
            return ResponseFactory.error(HttpStatus.UNAUTHORIZED, "Not authenticated");
        }
        StepUpVerifyResponse response = stepUpAuthService.verifyAndIssue(request.password(), principal);
        return ResponseFactory.success("Step-up verified", response);
    }

@Operation(summary = "SysAdmin login — validates password and returns JWT directly",
                security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/sysadminlogin")
    @PublicEndpoint("POST /api/v1/auth/sysadminlogin — SYSADMIN sign-in")
    public ResponseEntity<ApiResponse<AuthResponse>> sysAdminLogin(@RequestBody SysAdminLoginRequest request) {
        AuthResponse response = sysAdminAuthService.login(request);
        return ResponseFactory.success("SysAdmin login successful", response);
    }

    @Operation(summary = "SysAdmin OTP verification — validates OTP and issues JWT",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/sysadminlogin/verify")
    @PublicEndpoint("POST /api/v1/auth/sysadminlogin/verify — SYSADMIN sign-in, second step")
    public ResponseEntity<ApiResponse<AuthResponse>> sysAdminVerify(@RequestBody SysAdminOtpVerifyRequest request) {
        AuthResponse response = sysAdminAuthService.verify(request);
        return ResponseFactory.success("SysAdmin login successful", response);
    }

    @Operation(summary = "Bootstrap the first SYSADMIN account — only works when apiuser table is empty",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/bootstrap-sysadmin")
    @PublicEndpoint("POST /api/v1/auth/bootstrap-sysadmin — first SYSADMIN; guarded by its own token and only while no SYSADMIN exists")
    public ResponseEntity<ApiResponse<AuthResponse>> bootstrapSysAdmin(
            @RequestHeader(value = "X-Bootstrap-Token", required = false) String bootstrapToken,
            @RequestBody BootstrapSysAdminRequest request) {
        AuthResponse response = sysAdminAuthService.bootstrap(bootstrapToken, request);
        return ResponseFactory.success("SYSADMIN bootstrap completed", response);
    }

    @Operation(summary = "Create a new SYSADMIN account — requires existing SYSADMIN authentication",
               security = @SecurityRequirement(name = "bearerAuth"))
    @PreAuthorize("hasRole('SYSADMIN')")
    @PostMapping("/sysadmins")
    @RequiresPermission(menu = "SYSTEM_USERS")
    public ResponseEntity<ApiResponse<AuthResponse>> createSysAdmin(@RequestBody CreateSysAdminRequest request) {
        String caller = SecurityUtils.getCurrentUsername();
        AuthResponse response = sysAdminAuthService.createSysAdmin(
                request.getUsername(),
                request.getEmail(),
                request.getPassword(),
                "SYSADMIN account created by " + caller + " for user: " + request.getUsername(),
                "/api/v1/auth/sysadmins"
        );
        return ResponseFactory.success("SYSADMIN account created", response);
    }
}
