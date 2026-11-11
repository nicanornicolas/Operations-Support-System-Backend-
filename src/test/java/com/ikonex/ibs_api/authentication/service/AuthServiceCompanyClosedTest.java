package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.LoginRequest;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Owner, 2026-11-11: a retired company's accounts no longer sign in. */
class AuthServiceCompanyClosedTest {

    @Test
    void aRetiredCompanysStaffCannotSignInWithTheRightPassword() {
        CustomerUserRepository users = mock(CustomerUserRepository.class);
        CompanyRepository companies = mock(CompanyRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        AuthService service = new AuthService(users, mock(ApiUserRepository.class), mock(RoleRepository.class), encoder,
                mock(JwtUtil.class), mock(CustomerRepository.class), companies, mock(CompanyAssignment.class),
                mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        CustomerUser user = new CustomerUser();
        user.setUsername("admin@closed");
        user.setPassword("hash");
        user.setRole("01");
        user.setCompanyId("CMP-TST-002");
        when(users.findByUsername("admin@closed")).thenReturn(Optional.of(user));
        when(encoder.matches(anyString(), anyString())).thenReturn(true);
        Company closed = new Company();
        closed.setCode("CMP-TST-002");
        closed.setIsActive(false);
        when(companies.findByCode("CMP-TST-002")).thenReturn(Optional.of(closed));

        LoginRequest request = new LoginRequest();
        request.setUsername("admin@closed");
        request.setPassword("right-password");

        assertThatThrownBy(() -> service.login(request)).isInstanceOf(ApiException.class)
                .hasMessageContaining("closed")
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
