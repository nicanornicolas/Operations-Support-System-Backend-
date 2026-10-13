package com.ikonex.ibs_api.authentication.service;

import java.security.SecureRandom;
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
import com.ikonex.ibs_api.authentication.entity.OtpToken;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.authentication.repository.OtpTokenRepository;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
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
private static final int OTP_LENGTH = 6;
private static final int OTP_EXPIRY_MINS = 10;
private static final Pattern PASSWORD_POLICY = Pattern.compile("^(?=.*[0-9])(?=.*[a-z])(?=.*[A-Z]).{12,}$");

private final ApiUserRepository apiUserRepository;
private final OtpTokenRepository otpTokenRepository;
private final EmailSenderService emailSenderService;
private final JwtUtil jwtUtil;
private final PasswordEncoder passwordEncoder;
private final AuditLogService auditLogService;
private final Environment environment;

@Value("${app.bootstrap-token:}")
private String bootstrapToken;

@Value("${app.bootstrap-username:sysadmin}")
private String bootstrapUsername;

@Value("${app.bootstrap-email:}")
private String bootstrapEmail;

@Transactional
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
        // Invalidate all existing OTP tokens for the user's email
        otpTokenRepository.invalidateAllByEmail(user.getEmail());
        // Update the user's accesstime to the current time
        user.setAccesstime(LocalDateTime.now());
        apiUserRepository.save(user);

        // Create UserPrincipal
        UserPrincipal userPrincipal = UserPrincipal.builder()
                .username(user.getUsername())
                .role("SYSADMIN")
                .stationId(null)
                .companyId(null)
                .companyScope(null)
                .investorScope(null)
                .regionScope(null)
                .build();

        // Generate JWT token
        String jwtToken = jwtUtil.generateToken(userPrincipal);

        // Log that OTP bypass is active
        log.info("System Admin login successful for {} (OTP bypass active)", user.getUsername());

        // Return AuthResponse
        return AuthResponse.builder()
                .username(user.getUsername())
                .role("SYSADMIN")
                .token(jwtToken)
                .build();
    }

@Transactional
public AuthResponse verify(
        SysAdminOtpVerifyRequest request)
{
    ApiUser user = apiUserRepository
            .findByUsername(request.getUsername())
            .orElseThrow(() ->
                    new RuntimeException("User not found"));

    OtpToken token =
            otpTokenRepository
                    .findTopByEmailAndUsedFalseOrderByCreatedAtDesc(
                            user.getEmail())
                    .orElseThrow(() ->
                            new RuntimeException(
                                    "No active OTP found"));

    if(token.getExpiresAt()
            .isBefore(LocalDateTime.now()))
    {
        throw new RuntimeException(
                "OTP has expired");
    }

    if(!token.getOtp()
            .equals(request.getOtp()))
    {
        throw new RuntimeException(
                "Invalid OTP");
    }

    token.setUsed(true);
    otpTokenRepository.save(token);

        user.setAccesstime(LocalDateTime.now());
        apiUserRepository.save(user);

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
                .token(jwtToken)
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

private String generateOtp()
{
    SecureRandom random = new SecureRandom();

    int bound = (int)Math.pow(10, OTP_LENGTH);

    int value = random.nextInt(bound);

    return String.format(
            "%0" + OTP_LENGTH + "d",
            value);
}

private String buildOtpEmailBody(String otp)
{
    return """
            <html>
              <body style="font-family: Arial, sans-serif;">
                <h2>System Administrator Login</h2>

                <p>
                    Use the OTP below to complete your login.
                </p>

                <div style="
                    font-size:32px;
                    font-weight:bold;
                    letter-spacing:8px;
                    padding:16px;
                    background:#f4f4f4;
                    display:inline-block;
                    border-radius:8px;">
                    %s
                </div>

                <p>
                    This OTP expires in %d minutes.
                </p>
              </body>
            </html>
            """.formatted(
                    otp,
                    OTP_EXPIRY_MINS);
}
}
