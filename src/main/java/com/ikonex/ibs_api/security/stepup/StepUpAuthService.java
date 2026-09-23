package com.ikonex.ibs_api.security.stepup;

import com.ikonex.ibs_api.authentication.dto.StepUpVerifyResponse;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * Step-up re-authentication. Verifies the caller's password against the
 * DATABASE state (R-13 pattern — never JWT claims) and issues a 10-minute
 * {@code typ=step-up} token. Single 403 envelope for every failure path so
 * usernames can't be enumerated.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StepUpAuthService {

    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final ApiUserRepository apiUserRepository;
    private final CustomerUserRepository customerUserRepository;
    private final AuditLogService auditLogService;

    public StepUpVerifyResponse verifyAndIssue(String rawPassword, UserPrincipal principal) {
        if (rawPassword == null || rawPassword.isBlank() || principal == null) {
            throw new ApiException("Current password is required", HttpStatus.FORBIDDEN);
        }

        String storedHash = resolveStoredHash(principal);
        if (storedHash == null || !passwordEncoder.matches(rawPassword, storedHash)) {
            auditLogService.log(
                    principal.getUsername(),
                    AuditModules.AUTHENTICATION,
                    AuditModules.Sub.LOGIN,
                    AuditModules.Action.POST,
                    "Step-up verification FAILED for '" + principal.getUsername() + "'",
                    "/api/v1/auth/step-up/verify",
                    false);
            throw new ApiException("Incorrect password", HttpStatus.FORBIDDEN);
        }

        String token = jwtUtil.generateStepUpToken(principal.getUsername());
        Date expiresAt = new Date(System.currentTimeMillis() + JwtUtil.STEP_UP_TTL_MS);
        auditLogService.log(
                principal.getUsername(),
                AuditModules.AUTHENTICATION,
                AuditModules.Sub.LOGIN,
                AuditModules.Action.POST,
                "Step-up verification SUCCEEDED for '" + principal.getUsername() + "'",
                "/api/v1/auth/step-up/verify",
                true);
        log.info("[STEP-UP] verified principal '{}'", principal.getUsername());
        return new StepUpVerifyResponse(token, JwtUtil.STEP_UP_TTL_MS / 1000L, expiresAt);
    }

    private String resolveStoredHash(UserPrincipal principal) {
        String role = principal.getRole();
        if (SecurityUtils.ROLE_SYSADMIN.equalsIgnoreCase(role)) {
            ApiUser apiUser = apiUserRepository.findByUsername(principal.getUsername()).orElse(null);
            if (apiUser == null || Boolean.TRUE.equals(apiUser.getLocked())) {
                throw new ApiException("Incorrect password", HttpStatus.FORBIDDEN);
            }
            return apiUser.getLoginpassword();
        }

        CustomerUser customerUser = customerUserRepository.findByUsername(principal.getUsername()).orElse(null);
        if (customerUser == null
                || !Boolean.TRUE.equals(customerUser.getIsactive())
                || Boolean.TRUE.equals(customerUser.getAccountLocked())) {
            throw new ApiException("Incorrect password", HttpStatus.FORBIDDEN);
        }
        return customerUser.getPassword();
    }
}