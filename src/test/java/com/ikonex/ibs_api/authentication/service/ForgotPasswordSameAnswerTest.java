package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.ForgotPasswordRequest;
import com.ikonex.ibs_api.authentication.repository.OtpTokenRepository;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.notification.service.EmailSenderService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Forgot-password never tells an outsider whether an email is registered. */
class ForgotPasswordSameAnswerTest {

    private final CustomerUserRepository users = mock(CustomerUserRepository.class);
    private final OtpTokenRepository tokens = mock(OtpTokenRepository.class);
    private final EmailSenderService email = mock(EmailSenderService.class);
    private final com.ikonex.ibs_api.authentication.repository.ApiUserRepository apiUsers = mock(com.ikonex.ibs_api.authentication.repository.ApiUserRepository.class);
    private final OtpService service = new OtpService(tokens, users, email, mock(PasswordEncoder.class), apiUsers);

    @Test
    void anUnknownEmailSendsNothingAndDoesNotThrow() {
        when(users.findByEmail("nobody@example.test")).thenReturn(Optional.empty());
        assertFalse(service.sendOtp(request(" Nobody@Example.test ")));
        verify(email, never()).send(anyString(), anyString(), anyString(), anyBoolean());
        verify(tokens, never()).save(any());
    }

    @Test
    void aKnownEmailGetsACode() {
        when(users.findByEmail("jane@example.test")).thenReturn(Optional.of(CustomerUser.builder().username("jane").build()));
        assertTrue(service.sendOtp(request("jane@example.test")));
        verify(email).send(org.mockito.ArgumentMatchers.eq("jane@example.test"), anyString(), anyString(), anyBoolean());
    }

    private static ForgotPasswordRequest request(String address) {
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setEmail(address);
        return request;
    }
}
