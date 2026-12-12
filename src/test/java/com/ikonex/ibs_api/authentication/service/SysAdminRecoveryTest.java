package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.ForgotPasswordRequest;
import com.ikonex.ibs_api.authentication.dto.ResetPasswordWithOtpRequest;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.entity.OtpToken;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.authentication.repository.OtpTokenRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.systemsetup.repository.UsersRepository;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Platform administrators recover a password by email, and another administrator can set it. */
class SysAdminRecoveryTest {

    private final CustomerUserRepository users = mock(CustomerUserRepository.class);
    private final ApiUserRepository apiUsers = mock(ApiUserRepository.class);
    private final OtpTokenRepository tokens = mock(OtpTokenRepository.class);
    private final EmailSenderService email = mock(EmailSenderService.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final OtpService otp = new OtpService(tokens, users, email, encoder, apiUsers);

    private static ApiUser admin() {
        ApiUser a = new ApiUser();
        a.setUsername("mogada");
        a.setEmail("m@x.test");
        a.setLocked(true);
        a.setLoginattempts(5);
        return a;
    }

    private static ForgotPasswordRequest forgot(String e) {
        ForgotPasswordRequest r = new ForgotPasswordRequest();
        r.setEmail(e);
        return r;
    }

    private static ResetPasswordWithOtpRequest reset(String pw) {
        ResetPasswordWithOtpRequest r = new ResetPasswordWithOtpRequest();
        r.setEmail("m@x.test");
        r.setOtp("123456");
        r.setNewPassword(pw);
        return r;
    }

    @Test
    void anAdministratorEmailGetsACode() {
        when(users.findByEmail("m@x.test")).thenReturn(Optional.empty());
        when(apiUsers.findFirstByEmailIgnoreCase("m@x.test")).thenReturn(Optional.of(admin()));
        assertTrue(otp.sendOtp(forgot("M@x.test")));
        verify(email).send(org.mockito.ArgumentMatchers.eq("m@x.test"), anyString(), anyString(), anyBoolean());
    }

    @Test
    void anUnknownEmailStillSendsNothing() {
        when(users.findByEmail(anyString())).thenReturn(Optional.empty());
        when(apiUsers.findFirstByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());
        assertFalse(otp.sendOtp(forgot("nobody@x.test")));
        verify(email, never()).send(anyString(), anyString(), anyString(), anyBoolean());
    }

    private void validCode() {
        OtpToken t = OtpToken.builder().email("m@x.test").otp("123456").expiresAt(LocalDateTime.now().plusMinutes(5)).used(false).build();
        when(tokens.findTopByEmailAndPurposeAndUsedFalseOrderByCreatedAtDesc("m@x.test", OtpToken.PASSWORD_RESET)).thenReturn(Optional.of(t));
        when(users.findByEmail("m@x.test")).thenReturn(Optional.empty());
    }

    @Test
    void theCodeResetsAnAdministratorsPasswordAndUnlocksIt() {
        validCode();
        ApiUser a = admin();
        when(apiUsers.findFirstByEmailIgnoreCase("m@x.test")).thenReturn(Optional.of(a));
        when(encoder.encode("Str0ngPassw0rd!")).thenReturn("HASH");
        otp.resetPassword(reset("Str0ngPassw0rd!"));
        assertEquals("HASH", a.getLoginpassword());
        assertFalse(a.getLocked());
        assertEquals(0, a.getLoginattempts());
        verify(apiUsers).save(a);
    }

    @Test
    void aShortPasswordIsRefusedForAnAdministrator() {
        validCode();
        when(apiUsers.findFirstByEmailIgnoreCase("m@x.test")).thenReturn(Optional.of(admin()));
        assertThrows(ApiException.class, () -> otp.resetPassword(reset("short1A")));
        verify(apiUsers, never()).save(any());
    }

    @Test
    void anotherAdministratorCanSetAndUnlock() {
        AuditLogService audit = mock(AuditLogService.class);
        AccountRecoveryService recovery = new AccountRecoveryService(mock(UsersRepository.class), apiUsers, encoder, audit);
        ApiUser a = admin();
        when(apiUsers.findByUsername("mogada")).thenReturn(Optional.of(a));
        when(encoder.encode("Str0ngPassw0rd!")).thenReturn("HASH");
        recovery.resetSysAdminPassword("mogada", "Str0ngPassw0rd!");
        assertEquals("HASH", a.getLoginpassword());
        assertFalse(a.getLocked());
        assertEquals(0, a.getLoginattempts());
        assertThrows(ApiException.class, () -> recovery.resetSysAdminPassword("mogada", "weak"));
    }
}
