package com.ikonex.ibs_api.authentication.controller;

import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.SignInCodeRequest;
import com.ikonex.ibs_api.authentication.dto.SysAdminOtpVerifyRequest;
import com.ikonex.ibs_api.authentication.service.AuthService;
import com.ikonex.ibs_api.authentication.service.SysAdminAuthService;
import com.ikonex.ibs_api.platform.identity.LoginIdentity;
import com.ikonex.ibs_api.platform.tenancy.AccountCompanyLookup;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthControllerVerifyTest {

    @Mock AuthService authService;
    @Mock SysAdminAuthService sysAdminAuthService;
    @Mock AuditLogService auditLogService;
    @Mock AccountCompanyLookup accountCompany;
    @Mock LoginIdentity loginIdentity;
    @InjectMocks AuthController controller;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void runWork() {
        when(accountCompany.runForAccount(any(), anyString(), any())).thenAnswer(i -> ((Supplier<Object>) i.getArgument(2)).get());
    }

    private static SignInCodeRequest request(String username, String code, String role) {
        SignInCodeRequest r = new SignInCodeRequest();
        r.setUsername(username);
        r.setCode(code);
        r.setRole(role);
        return r;
    }

    @Test
    void roleSysadminGoesToThePlatformAdministratorCheck() {
        when(loginIdentity.toUsername("sysadmin")).thenReturn("sysadmin");
        when(sysAdminAuthService.verify(any())).thenReturn(AuthResponse.builder().username("sysadmin").role("SYSADMIN").token("t").build());
        controller.verifySignInCode(null, request("sysadmin", "123456", "SYSADMIN"));
        ArgumentCaptor<SysAdminOtpVerifyRequest> sent = ArgumentCaptor.forClass(SysAdminOtpVerifyRequest.class);
        verify(sysAdminAuthService).verify(sent.capture());
        assertEquals("sysadmin", sent.getValue().getUsername());
        assertEquals("123456", sent.getValue().getOtp());
        verify(authService, never()).verifySignInCode(anyString(), anyString());
    }

    @Test
    void companyAccountTypingAnEmailIsResolvedToItsUsername() {
        when(loginIdentity.find("jane@acme.com")).thenReturn(Optional.of(
                new LoginIdentity.Account(LoginIdentity.Kind.USER, "jane", null, true)));
        when(loginIdentity.toUsername("jane@acme.com")).thenReturn("jane");
        when(authService.verifySignInCode("jane", "123456")).thenReturn(AuthResponse.builder().username("jane").role("01").token("t").build());
        controller.verifySignInCode(null, request("jane@acme.com", "123456", "01"));
        verify(authService).verifySignInCode("jane", "123456");
        verify(sysAdminAuthService, never()).verify(any());
    }

    @Test
    void withoutARoleTheIdentifierDecides() {
        when(loginIdentity.find("root@x.com")).thenReturn(Optional.of(
                new LoginIdentity.Account(LoginIdentity.Kind.SYSADMIN, "root", null, true)));
        when(loginIdentity.toUsername("root@x.com")).thenReturn("root");
        when(sysAdminAuthService.verify(any())).thenReturn(AuthResponse.builder().token("t").build());
        controller.verifySignInCode(null, request("root@x.com", "123456", null));
        ArgumentCaptor<SysAdminOtpVerifyRequest> sent = ArgumentCaptor.forClass(SysAdminOtpVerifyRequest.class);
        verify(sysAdminAuthService).verify(sent.capture());
        assertEquals("root", sent.getValue().getUsername());
    }

    @Test
    void anUnclearIdentifierStaysOnTheCompanyPath() {
        when(loginIdentity.find("mogada")).thenReturn(Optional.empty());
        when(loginIdentity.toUsername("mogada")).thenReturn("mogada");
        when(authService.verifySignInCode("mogada", "123456")).thenReturn(AuthResponse.builder().token("t").build());
        controller.verifySignInCode(null, request("mogada", "123456", null));
        verify(authService).verifySignInCode("mogada", "123456");
        verify(sysAdminAuthService, never()).verify(any());
    }
}
