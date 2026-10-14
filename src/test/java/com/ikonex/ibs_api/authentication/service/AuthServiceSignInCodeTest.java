package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.AuthResponse;
import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which accounts the staged sign-in code reaches. */
class AuthServiceSignInCodeTest {

    private CustomerUserRepository users;
    private SignInCodeService signInCode;
    private AuthService service;

    @BeforeEach
    void setUp() {
        users = mock(CustomerUserRepository.class);
        signInCode = mock(SignInCodeService.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.matches(anyString(), anyString())).thenReturn(true);
        JwtUtil jwt = mock(JwtUtil.class);
        when(jwt.generateToken(any())).thenReturn("jwt");
        service = new AuthService(users, mock(ApiUserRepository.class), mock(RoleRepository.class), encoder, jwt,
                mock(CustomerRepository.class), mock(CompanyRepository.class), mock(CompanyAssignment.class),
                mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                signInCode);
    }

    @Test
    void staffGetACodeAndNoTokenWhenCodesAreOnForStaff() {
        account("jane", "02");
        when(signInCode.requiredForStaff()).thenReturn(true);

        AuthResponse response = service.login(login("jane"));

        assertTrue(response.getCodeRequired());
        assertNull(response.getToken());
        verify(signInCode).issue("jane@example.test");
    }

    @Test
    void investorsStayOnPasswordOnly() {
        account("partner", "04");
        when(signInCode.requiredForStaff()).thenReturn(true);
        when(signInCode.deliveryCheckForStaff()).thenReturn(true);

        AuthResponse response = service.login(login("partner"));

        assertEquals("jwt", response.getToken());
        verify(signInCode, never()).issue(any());
        verify(signInCode, never()).checkDelivery(any(), any());
    }

    @Test
    void inLogModeStaffSignInAsBeforeAndTheEmailIsChecked() {
        account("jane", "03");
        when(signInCode.deliveryCheckForStaff()).thenReturn(true);

        AuthResponse response = service.login(login("jane"));

        assertEquals("jwt", response.getToken());
        verify(signInCode).checkDelivery("jane", "jane@example.test");
        verify(signInCode, never()).issue(any());
    }

    @Test
    void offChangesNothing() {
        account("jane", "01");
        AuthResponse response = service.login(login("jane"));
        assertEquals("jwt", response.getToken());
        verify(signInCode, never()).issue(any());
        verify(signInCode, never()).checkDelivery(any(), any());
    }

    @Test
    void theSecondStepIssuesTheSession() {
        account("jane", "02");
        AuthResponse response = service.verifySignInCode("jane", "123456");
        verify(signInCode).verify("jane@example.test", "123456");
        assertEquals("jwt", response.getToken());
    }

    @Test
    void anAccountOfAnotherOrganisationIsRefusedLikeAWrongPassword() {
        CustomerUser user = CustomerUser.builder().username("jane").role("02").email("jane@example.test")
                .password("hash").isActive(true).companyId("CMP-BEDAK").build();
        when(users.findByUsername("jane")).thenReturn(Optional.of(user));
        LoginRequest request = login("jane");
        request.setOrganisation("CMP-ADRINOLD");

        com.ikonex.ibs_api.common.exception.ApiException e =
                org.junit.jupiter.api.Assertions.assertThrows(com.ikonex.ibs_api.common.exception.ApiException.class, () -> service.login(request));
        assertEquals("Invalid username or password", e.getMessage());
        assertEquals(0, user.getFailedLoginAttempts() == null ? 0 : user.getFailedLoginAttempts());

        request.setOrganisation("cmp-bedak");
        assertEquals("jwt", service.login(request).getToken());
    }

    private void account(String username, String role) {
        CustomerUser user = CustomerUser.builder().username(username).role(role).email(username + "@example.test")
                .password("hash").isActive(true).build();
        when(users.findByUsername(username)).thenReturn(Optional.of(user));
    }

    private static LoginRequest login(String username) {
        LoginRequest request = new LoginRequest();
        request.setUsername(username);
        request.setPassword("Password123x");
        return request;
    }
}
