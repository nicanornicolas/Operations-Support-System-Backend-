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
}