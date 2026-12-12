package com.ikonex.ibs_api.authentication.controller;

import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.authentication.service.SysAdminAuthService;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.platform.identity.LoginIdentity;
import com.ikonex.ibs_api.platform.tenancy.AccountCompanyLookup;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthControllerSysAdminTest {

    @Mock AuthService authService;
    @Mock SysAdminAuthService sysAdminAuthService;
    @Mock AuditLogService auditLogService;
    @Mock AccountCompanyLookup accountCompany;
    @Mock LoginIdentity loginIdentity;
    @Mock ApiUserRepository apiUserRepository;
    @Mock CustomerUserRepository customerUserRepository;
    @Mock PasswordEncoder passwordEncoder;
    @InjectMocks AuthController controller;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(accountCompany.runForAccount(any(), anyString(), any())).thenAnswer(i -> ((Supplier<Object>) i.getArgument(2)).get());
        when(loginIdentity.toUsername("ben")).thenReturn("ben");
        ApiUser sysAdmin = new ApiUser();
        sysAdmin.setUsername("ben");
        sysAdmin.setLoginpassword("sys-hash");
        when(apiUserRepository.findByUsername("ben")).thenReturn(Optional.of(sysAdmin));
        when(passwordEncoder.matches("pw", "sys-hash")).thenReturn(true);
        when(passwordEncoder.matches("pw", "co-hash")).thenReturn(true);   // the copy kept the password
        when(sysAdminAuthService.login(any())).thenReturn(AuthResponse.builder().role("SYSADMIN").token("t").build());
    }

    private static LoginRequest request() {
        LoginRequest r = new LoginRequest();
        r.setUsername("ben");
        r.setPassword("pw");
        return r;
    }

    private CustomerUser copy(Boolean active, Boolean canLogin, LocalDateTime deleted) {
        CustomerUser u = new CustomerUser();
        u.setUsername("ben");
        u.setPassword("co-hash");
        u.setIsactive(active);
        u.setCanLogin(canLogin);
        u.setDeletedAt(deleted);
        when(customerUserRepository.findByUsername("ben")).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    void aRetiredCompanylessCopyDoesNotTakeTheSignInFromTheAdministrator() {
        copy(false, false, null);
        controller.login(null, null, request());
        verify(sysAdminAuthService).login(any());
        verify(authService, never()).login(any());
    }

    @Test
    void aDeletedCopyDoesNotEither() {
        copy(true, true, LocalDateTime.now());
        controller.login(null, null, request());
        verify(sysAdminAuthService).login(any());
    }

    @Test
    void anActiveCompanyAccountWithTheSamePasswordStillWins() {
        copy(true, true, null);
        when(authService.login(any())).thenReturn(AuthResponse.builder().role("01").token("t").build());
        controller.login(null, null, request());
        verify(authService).login(any());
        verify(sysAdminAuthService, never()).login(any());
    }
}
