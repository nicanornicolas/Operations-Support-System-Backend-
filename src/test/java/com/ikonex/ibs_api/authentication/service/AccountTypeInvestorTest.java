package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.AccountTypeRequest;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.JwtUtil;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The sign-in page lets a company-less investor in without naming an organisation. */
class AccountTypeInvestorTest {

    @Test
    void anInvestorWithNoCompanyIsAnInvestor() {
        assertEquals("INVESTOR", typeOf("04", null));
        assertEquals("INVESTOR", typeOf("NETWORK_PARTNER", " "));
    }

    @Test
    void anInvestorTiedToACompanyAndStaffStayCompanyAccounts() {
        assertEquals("CUSTOMER", typeOf("04", "CMP-BEDAK"));
        assertEquals("CUSTOMER", typeOf("02", "CMP-BEDAK"));
    }

    private static String typeOf(String role, String company) {
        CustomerUserRepository users = mock(CustomerUserRepository.class);
        ApiUserRepository admins = mock(ApiUserRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.matches(anyString(), anyString())).thenReturn(true);
        CustomerUser user = CustomerUser.builder().username("partner").password("hash").role(role).companyId(company).build();
        when(admins.findByUsername("partner")).thenReturn(Optional.empty());
        when(users.findByUsername("partner")).thenReturn(Optional.of(user));
        AuthService service = new AuthService(users, admins, mock(RoleRepository.class), encoder, mock(JwtUtil.class),
                mock(CustomerRepository.class), mock(CompanyRepository.class), mock(CompanyAssignment.class),
                mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));
        return service.determineAccountType(new AccountTypeRequest("partner", "secret")).getAccountType();
    }
}
