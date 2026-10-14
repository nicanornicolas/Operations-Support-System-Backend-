package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.entity.OtpToken;
import com.ikonex.ibs_api.authentication.repository.OtpTokenRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SignInCodeServiceTest {

    private OtpTokenRepository tokens;
    private EmailSenderService email;
    private SignInCodeService service;

    @BeforeEach
    void setUp() {
        tokens = mock(OtpTokenRepository.class);
        email = mock(EmailSenderService.class);
        when(tokens.save(any(OtpToken.class))).thenAnswer(i -> i.getArgument(0));
        service = new SignInCodeService("ALL", tokens, email, mock(AuditLogService.class));
    }

    @Test
    void modesAreReadStrictly() {
        assertEquals(SignInCodeService.Mode.OFF, SignInCodeService.parse(null));
        assertEquals(SignInCodeService.Mode.LOG, SignInCodeService.parse(" log "));
        assertThrows(IllegalStateException.class, () -> SignInCodeService.parse("ON"));
    }

    @Test
    void whoNeedsACodeInEachMode() {
        var off = new SignInCodeService("OFF", tokens, email, mock(AuditLogService.class));
        assertFalse(off.requiredForSysAdmin());
        assertFalse(off.requiredForStaff());
        var sys = new SignInCodeService("SYSADMIN", tokens, email, mock(AuditLogService.class));
        assertTrue(sys.requiredForSysAdmin());
        assertFalse(sys.requiredForStaff());
        assertFalse(sys.deliveryCheckForStaff());
        var log = new SignInCodeService("LOG", tokens, email, mock(AuditLogService.class));
        assertTrue(log.requiredForSysAdmin());
        assertFalse(log.requiredForStaff());
        assertTrue(log.deliveryCheckForStaff());
        assertTrue(service.requiredForStaff());
    }

    @Test
    void theCodeIsEmailedAndOnlyItsHashIsStored() {
        service.issue("Jane@Example.test");

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(email).sendStrict(eq("jane@example.test"), anyString(), body.capture(), eq(true));
        String code = codeIn(body.getValue());
        ArgumentCaptor<OtpToken> saved = ArgumentCaptor.forClass(OtpToken.class);
        verify(tokens).save(saved.capture());
        assertEquals(OtpToken.SIGN_IN, saved.getValue().getPurpose());
        assertNotEquals(code, saved.getValue().getOtp());
        assertEquals(SignInCodeService.hash(code), saved.getValue().getOtp());
        verify(tokens).invalidateAllByEmailAndPurpose("jane@example.test", OtpToken.SIGN_IN);
    }

    @Test
    void anAccountWithoutAnEmailIsToldSo() {
        ApiException e = assertThrows(ApiException.class, () -> service.issue(" "));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        verify(email, never()).sendStrict(anyString(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void aFailedSendIsAnErrorAndTheCodeIsEnded() {
        doThrow(new IllegalStateException("No active email provider")).when(email).sendStrict(anyString(), anyString(), anyString(), anyBoolean());
        ApiException e = assertThrows(ApiException.class, () -> service.issue("jane@example.test"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatus());
        ArgumentCaptor<OtpToken> saved = ArgumentCaptor.forClass(OtpToken.class);
        verify(tokens, times(2)).save(saved.capture());
        assertTrue(saved.getValue().isUsed());
    }

    @Test
    void theRightCodeIsAcceptedOnce() {
        OtpToken token = waiting("123456", LocalDateTime.now().plusMinutes(5));
        service.verify("jane@example.test", "123456");
        assertTrue(token.isUsed());
    }

    @Test
    void onlyASignInCodeIsLookedUp() {
        waiting("123456", LocalDateTime.now().plusMinutes(5));
        service.verify("jane@example.test", "123456");
        verify(tokens).findTopByEmailAndPurposeAndUsedFalseOrderByCreatedAtDesc("jane@example.test", OtpToken.SIGN_IN);
    }

    @Test
    void anExpiredCodeIsRefused() {
        OtpToken token = waiting("123456", LocalDateTime.now().minusMinutes(1));
        assertThrows(ApiException.class, () -> service.verify("jane@example.test", "123456"));
        assertTrue(token.isUsed());
    }

    @Test
    void fiveWrongCodesEndIt() {
        OtpToken token = waiting("123456", LocalDateTime.now().plusMinutes(5));
        for (int i = 0; i < 4; i++) {
            assertThrows(ApiException.class, () -> service.verify("jane@example.test", "000000"));
            assertFalse(token.isUsed());
        }
        ApiException last = assertThrows(ApiException.class, () -> service.verify("jane@example.test", "000000"));
        assertEquals("Too many wrong codes. Sign in again.", last.getMessage());
        assertTrue(token.isUsed());
    }

    @Test
    void theDeliveryCheckRunsOncePerDayAndNeverThrows() {
        var log = new SignInCodeService("LOG", tokens, email, mock(AuditLogService.class));
        assertEquals(SignInCodeService.Delivery.SENT, log.checkDelivery("jane", "jane@example.test"));
        assertEquals(SignInCodeService.Delivery.ALREADY_CHECKED_TODAY, log.checkDelivery("JANE", "jane@example.test"));
        assertEquals(SignInCodeService.Delivery.NO_EMAIL, log.checkDelivery("tom", null));
        doThrow(new IllegalStateException("SMTP refused")).when(email).sendStrict(eq("ann@example.test"), anyString(), anyString(), anyBoolean());
        assertEquals(SignInCodeService.Delivery.SEND_FAILED, log.checkDelivery("ann", "ann@example.test"));
        verify(tokens, never()).save(any());
    }

    private OtpToken waiting(String code, LocalDateTime expiresAt) {
        OtpToken token = OtpToken.builder().id(1L).email("jane@example.test").otp(SignInCodeService.hash(code))
                .purpose(OtpToken.SIGN_IN).expiresAt(expiresAt).used(false).createdAt(LocalDateTime.now()).build();
        when(tokens.findTopByEmailAndPurposeAndUsedFalseOrderByCreatedAtDesc("jane@example.test", OtpToken.SIGN_IN))
                .thenReturn(Optional.of(token));
        return token;
    }

    private static String codeIn(String body) {
        Matcher m = Pattern.compile(">(\\d{6})<").matcher(body);
        assertTrue(m.find(), "the email carries a six-digit code");
        return m.group(1);
    }
}
