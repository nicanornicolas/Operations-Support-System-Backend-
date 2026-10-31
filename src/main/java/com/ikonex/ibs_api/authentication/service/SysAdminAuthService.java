package com.ikonex.ibs_api.authentication.service;

import java.time.LocalDateTime;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.SysAdminLoginRequest;
import com.ikonex.ibs_api.authentication.dto.SysAdminOtpVerifyRequest;
import com.ikonex.ibs_api.authentication.dto.BootstrapSysAdminRequest;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class SysAdminAuthService
{
private static final Pattern PASSWORD_POLICY = Pattern.compile("^(?=.*[0-9])(?=.*[a-z])(?=.*[A-Z]).{12,}$");

private final ApiUserRepository apiUserRepository;
private final JwtUtil jwtUtil;
private final PasswordEncoder passwordEncoder;
private final SignInCodeService signInCode;
private final AuditLogService auditLogService;
private final Environment environment;

@Value("${app.bootstrap-token:}")
private String bootstrapToken;

@Value("${app.bootstrap-username:sysadmin}")
private String bootstrapUsername;

@Value("${app.bootstrap-email:}")
private String bootstrapEmail;

/** Wrong passwords are counted (and lock the account at five), so they are not rolled back. */
@Transactional(noRollbackFor = ApiException.class)
    public AuthResponse login(SysAdminLoginRequest request)
    {
        ApiUser user = apiUserRepository
                .findByUsername(request.getUsername())
                .orElseThrow(() ->
                        new ApiException("Invalid username or password", HttpStatus.UNAUTHORIZED));

        if(Boolean.TRUE.equals(user.getLocked()))
        {
            throw new RuntimeException(
                    "Account locked. Contact administrator.");
        }

        if(!passwordEncoder.matches(
                request.getPassword(),
                user.getLoginpassword()))
        {
            user.setLoginattempts(
                    user.getLoginattempts() == null
                            ? 1
                            : user.getLoginattempts() + 1);

            if(user.getLoginattempts() >= 5)
            {
                user.setLocked(true);
            }

            apiUserRepository.save(user);

            throw new ApiException(
                    "Invalid username or password", HttpStatus.UNAUTHORIZED);
        }

        // Success
        user.setLoginattempts(0);
        user.setAccesstime(LocalDateTime.now());
        apiUserRepository.save(user);

        if (signInCode.requiredForSysAdmin()) {
            signInCode.issue(user.getEmail());
            log.info("System Admin password accepted for {}; sign-in code sent", user.getUsername());
            return AuthResponse.builder()
                    .username(user.getUsername())
                    .role("SYSADMIN")
                    .codeRequired(true)
                    .build();
        }

        log.info("System Admin login successful for {} (auth.signin-code=OFF)", user.getUsername());
        return session(user);
    }

    /** Second step: the emailed sign-in code. Wrong codes are counted, so they are not rolled back. */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse verify(SysAdminOtpVerifyRequest request) {
        ApiUser user = apiUserRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new ApiException("No sign-in code is waiting. Sign in again.", HttpStatus.UNAUTHORIZED));
        if (Boolean.TRUE.equals(user.getLocked())) {
            throw new ApiException("Account locked. Contact administrator.", HttpStatus.FORBIDDEN);
        }
        signInCode.verify(user.getEmail(), request.getOtp());
        user.setAccesstime(LocalDateTime.now());
        apiUserRepository.save(user);
        return session(user);
    }

    private AuthResponse session(ApiUser user) {
        UserPrincipal userPrincipal = UserPrincipal.builder()
                .username(user.getUsername())
                .role("SYSADMIN")
                .stationId(null)
                .companyId(null)
                .companyScope(null)
                .investorScope(null)
                .regionScope(null)
                .build();
        return AuthResponse.builder()
                .username(user.getUsername())
                .role("SYSADMIN")
                .token(jwtUtil.generateToken(userPrincipal))
                .build();
    }

    static void requirePasswordPolicy(String password) {
        if (password == null || password.isBlank() || !PASSWORD_POLICY.matcher(password).matches()) {
            throw new ApiException("Password must be at least 12 characters with at least one number, one lowercase, and one uppercase letter",
                    HttpStatus.BAD_REQUEST);
        }
    }

    @Transactional
    public synchronized AuthResponse createSysAdmin(
            String username,
            String email,
            String password,
            String auditAction,
            String auditEndpoint) {
        requirePasswordPolicy(password);

        if (apiUserRepository.findByUsername(username).isPresent()) {
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        }

        ApiUser user = new ApiUser();
        user.setUsername(username);
        user.setEmail(email);
        user.setLoginpassword(passwordEncoder.encode(password));
        user.setLocked(false);
        user.setLoginattempts(0);

        apiUserRepository.save(user);

        auditLogService.log(
                username,
                AuditModules.AUTHENTICATION,
                AuditModules.Sub.SYSADMIN_CREATE,
                AuditModules.Action.POST,
                auditAction,
                auditEndpoint,
                true
        );

        UserPrincipal userPrincipal = UserPrincipal.builder()
                .username(user.getUsername())
                .role("SYSADMIN")
                .stationId(null)
                .companyId(null)
                .companyScope(null)
                .investorScope(null)
                .regionScope(null)
                .build();

        String jwtToken = jwtUtil.generateToken(userPrincipal);

        return AuthResponse.builder()
                .username(username)
                .role("SYSADMIN")
                .token(jwtToken)
                .build();
    }

    @Transactional
    public synchronized AuthResponse bootstrap(String providedToken, BootstrapSysAdminRequest request) {
        long userCount = apiUserRepository.count();
        if (userCount > 0) {
            throw new ApiException("Bootstrap already completed", HttpStatus.CONFLICT);
        }

        if (bootstrapToken == null || bootstrapToken.isBlank()) {
            throw new ApiException("Bootstrap token is not configured on the server", HttpStatus.INTERNAL_SERVER_ERROR);
        }
        if (providedToken == null || !providedToken.equals(bootstrapToken)) {
            throw new ApiException("Invalid bootstrap token", HttpStatus.FORBIDDEN);
        }

        String email = request.getEmail();
        if (email == null || email.isBlank()) {
            if (bootstrapEmail == null || bootstrapEmail.isBlank()) {
                throw new ApiException("Bootstrap email is required", HttpStatus.BAD_REQUEST);
            }
            email = bootstrapEmail;
        }

        String username = bootstrapUsername;
        if (username == null || username.isBlank()) {
            username = "sysadmin";
        }

        return createSysAdmin(
                username,
                email,
                request.getPassword(),
                "SYSADMIN bootstrap completed for user: " + username,
                "/api/v1/auth/bootstrap-sysadmin"
        );
    }
}
