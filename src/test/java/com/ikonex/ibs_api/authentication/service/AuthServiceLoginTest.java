package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceLoginTest {

    @Test
    void mogadaLoginNoLongerCreatesOrResetsAnyUser() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);

        when(userRepo.findByUsername("mogada")).thenReturn(Optional.empty());

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        LoginRequest request = new LoginRequest();
        request.setUsername("mogada");
        request.setPassword("pass@word1");

        ApiException ex = assertThrows(ApiException.class, () -> service.login(request));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());

        verify(userRepo, never()).save(any(CustomerUser.class));
        verify(roleRepo, never()).save(any());
    }

    private AuthService serviceWith(CustomerUserRepository userRepo, PasswordEncoder encoder, JwtUtil jwtUtil) {
        return new AuthService(userRepo, mock(ApiUserRepository.class), mock(RoleRepository.class), encoder, jwtUtil,
                mock(CustomerRepository.class), mock(CompanyRepository.class),
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));
    }

    private static LoginRequest request(String user) {
        LoginRequest request = new LoginRequest();
        request.setUsername(user);
        request.setPassword("pass@word1");
        return request;
    }

    private static CustomerUser account(Boolean isActive, Boolean canLogin) {
        CustomerUser user = new CustomerUser();
        user.setUsername("jane");
        user.setPassword("hash");
        user.setRole("05");
        user.setIsactive(isActive);
        user.setCanLogin(canLogin);
        return user;
    }

    @Test
    void aDeactivatedAccountIsToldSoAfterTheRightPassword() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.matches("pass@word1", "hash")).thenReturn(true);
        when(userRepo.findByUsername("jane")).thenReturn(Optional.of(account(false, false)));

        ApiException ex = assertThrows(ApiException.class, () -> serviceWith(userRepo, encoder, mock(JwtUtil.class)).login(request("jane")));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals(AuthService.DEACTIVATED_MESSAGE, ex.getMessage());
    }

    @Test
    void anAccountNotAllowedToSignInIsRefusedEvenWhenActive() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.matches("pass@word1", "hash")).thenReturn(true);
        when(userRepo.findByUsername("jane")).thenReturn(Optional.of(account(true, false)));

        ApiException ex = assertThrows(ApiException.class, () -> serviceWith(userRepo, encoder, mock(JwtUtil.class)).login(request("jane")));
        assertEquals(AuthService.DEACTIVATED_MESSAGE, ex.getMessage());
    }

    @Test
    void aWrongPasswordNeverRevealsTheAccountIsDeactivated() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.matches("pass@word1", "hash")).thenReturn(false);
        when(userRepo.findByUsername("jane")).thenReturn(Optional.of(account(false, false)));

        ApiException ex = assertThrows(ApiException.class, () -> serviceWith(userRepo, encoder, mock(JwtUtil.class)).login(request("jane")));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
    }

    @Test
    void aMissingActiveFlagCountsAsAllowedLikeTheLookup() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwt = mock(JwtUtil.class);
        when(encoder.matches("pass@word1", "hash")).thenReturn(true);
        when(jwt.generateToken(any())).thenReturn("t");
        when(userRepo.findByUsername("jane")).thenReturn(Optional.of(account(null, null)));

        assertEquals("t", serviceWith(userRepo, encoder, jwt).login(request("jane")).getToken());
    }
}
