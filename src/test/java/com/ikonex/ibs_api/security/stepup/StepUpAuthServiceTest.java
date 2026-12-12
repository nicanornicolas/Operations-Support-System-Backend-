package com.ikonex.ibs_api.security.stepup;

import com.ikonex.ibs_api.authentication.dto.StepUpVerifyResponse;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StepUpAuthServiceTest {

    private final PasswordEncoder passwordEncoderResultField = mock(PasswordEncoder.class);
    private final JwtUtil jwtUtil = mock(JwtUtil.class);
    private final ApiUserRepository apiUserRepository = mock(ApiUserRepository.class);
    private final CustomerUserRepository customerUserRepository = mock(CustomerUserRepository.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);

    private StepUpAuthService service() {
        return new StepUpAuthService(passwordEncoderResultField, jwtUtil, apiUserRepository,
                customerUserRepository, auditLogService);
    }

    @Test
    void staffPasswordIssuesTenMinuteToken() {
        authAs("staff1", "01");
        CustomerUser user = CustomerUser.builder()
                .username("staff1")
                .password("hash")
                .isActive(true)
                .build();
        when(customerUserRepository.findByUsername("staff1")).thenReturn(Optional.of(user));
        when(passwordEncoderResultField.matches("secret", "hash")).thenReturn(true);
        when(jwtUtil.generateStepUpToken("staff1")).thenReturn("tk");

        StepUpVerifyResponse response = service().verifyAndIssue("secret", principal());

        assertEquals("tk", response.token());
        assertEquals(600L, response.expiresInSeconds());
        assertNotNull(response.expiresAt());
    }

    @Test
    void wrongPasswordIsRejectedWith403() {
        authAs("staff1", "01");
        CustomerUser user = CustomerUser.builder()
                .username("staff1")
                .password("hash")
                .isActive(true)
                .build();
        when(customerUserRepository.findByUsername("staff1")).thenReturn(Optional.of(user));
        when(passwordEncoderResultField.matches(anyString(), anyString())).thenReturn(false);

        assertThrows(ApiException.class, () -> service().verifyAndIssue("nope", principal()));
    }

    @Test
    void inactiveCustomerIsRejected() {
        authAs("staff1", "01");
        CustomerUser user = CustomerUser.builder()
                .username("staff1")
                .password("hash")
                .isActive(false)
                .build();
        when(customerUserRepository.findByUsername("staff1")).thenReturn(Optional.of(user));

        assertThrows(ApiException.class, () -> service().verifyAndIssue("hash", principal()));
    }

    @Test
    void lockedSysadminIsRejected() {
        authAs("root", "SYSADMIN");
        ApiUser admin = new ApiUser();
        admin.setUsername("root");
        admin.setLoginpassword("hash");
        admin.setLocked(true);
        when(apiUserRepository.findByUsername("root")).thenReturn(Optional.of(admin));

        assertThrows(ApiException.class, () -> service().verifyAndIssue("hash", principal()));
    }

    @Test
    void unknownUserIsRejected() {
        authAs("ghost", "03");
        when(customerUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertThrows(ApiException.class, () -> service().verifyAndIssue("hash", principal()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authAs(String username, String role) {
        UserPrincipal principal = UserPrincipal.builder()
                .username(username)
                .role(role)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null));
    }

    private UserPrincipal principal() {
        return (UserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}