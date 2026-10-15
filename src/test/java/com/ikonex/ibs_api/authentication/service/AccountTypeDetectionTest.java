package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.dto.AccountTypeRequest;
import com.ikonex.ibs_api.authentication.dto.AccountTypeResponse;
import com.ikonex.ibs_api.authentication.entity.ApiUser;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountTypeDetectionTest {

    @Test
    void customerOnlyCorrectPasswordReturnsCustomer() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        CustomerUser customerUser = new CustomerUser();
        customerUser.setUsername("customer1");
        customerUser.setPassword("encoded-pass");

        when(apiUserRepo.findByUsername("customer1")).thenReturn(Optional.empty());
        when(userRepo.findByUsername("customer1")).thenReturn(Optional.of(customerUser));
        when(encoder.matches("pass123", "encoded-pass")).thenReturn(true);

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest("customer1", "pass123"));

        assertEquals("CUSTOMER", response.getAccountType());
    }

    @Test
    void customerOnlyWrongPasswordReturnsInvalid() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        CustomerUser customerUser = new CustomerUser();
        customerUser.setUsername("customer1");
        customerUser.setPassword("encoded-pass");

        when(apiUserRepo.findByUsername("customer1")).thenReturn(Optional.empty());
        when(userRepo.findByUsername("customer1")).thenReturn(Optional.of(customerUser));
        when(encoder.matches("wrongpass", "encoded-pass")).thenReturn(false);

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest("customer1", "wrongpass"));

        assertEquals("INVALID", response.getAccountType());
    }

    @Test
    void sysAdminOnlyCorrectPasswordReturnsSysAdmin() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        ApiUser apiUser = new ApiUser();
        apiUser.setUsername("sysadmin1");
        apiUser.setLoginpassword("encoded-pass");

        when(apiUserRepo.findByUsername("sysadmin1")).thenReturn(Optional.of(apiUser));
        when(userRepo.findByUsername("sysadmin1")).thenReturn(Optional.empty());
        when(encoder.matches("pass123", "encoded-pass")).thenReturn(true);

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest("sysadmin1", "pass123"));

        assertEquals("SYSADMIN", response.getAccountType());
    }

    @Test
    void sysAdminOnlyWrongPasswordReturnsInvalid() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        ApiUser apiUser = new ApiUser();
        apiUser.setUsername("sysadmin1");
        apiUser.setLoginpassword("encoded-pass");

        when(apiUserRepo.findByUsername("sysadmin1")).thenReturn(Optional.of(apiUser));
        when(userRepo.findByUsername("sysadmin1")).thenReturn(Optional.empty());
        when(encoder.matches("wrongpass", "encoded-pass")).thenReturn(false);

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest("sysadmin1", "wrongpass"));

        assertEquals("INVALID", response.getAccountType());
    }

    @Test
    void bothTablesPreferSysAdminCorrectPasswordReturnsSysAdmin() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        ApiUser apiUser = new ApiUser();
        apiUser.setUsername("shareduser");
        apiUser.setLoginpassword("sys-encoded");

        CustomerUser customerUser = new CustomerUser();
        customerUser.setUsername("shareduser");
        customerUser.setPassword("cust-encoded");

        when(apiUserRepo.findByUsername("shareduser")).thenReturn(Optional.of(apiUser));
        when(userRepo.findByUsername("shareduser")).thenReturn(Optional.of(customerUser));
        when(encoder.matches("pass123", "sys-encoded")).thenReturn(true);

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest("shareduser", "pass123"));

        assertEquals("SYSADMIN", response.getAccountType());
    }

    @Test
    void bothTablesPreferSysAdminWrongPasswordReturnsInvalid() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        ApiUser apiUser = new ApiUser();
        apiUser.setUsername("shareduser");
        apiUser.setLoginpassword("sys-encoded");

        CustomerUser customerUser = new CustomerUser();
        customerUser.setUsername("shareduser");
        customerUser.setPassword("cust-encoded");

        when(apiUserRepo.findByUsername("shareduser")).thenReturn(Optional.of(apiUser));
        when(userRepo.findByUsername("shareduser")).thenReturn(Optional.of(customerUser));
        when(encoder.matches("wrongpass", "sys-encoded")).thenReturn(false);

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest("shareduser", "wrongpass"));

        assertEquals("INVALID", response.getAccountType());
    }

    @Test
    void neitherTableReturnsInvalid() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        when(apiUserRepo.findByUsername("nobody")).thenReturn(Optional.empty());
        when(userRepo.findByUsername("nobody")).thenReturn(Optional.empty());

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest("nobody", "pass123"));

        assertEquals("INVALID", response.getAccountType());
    }

    @Test
    void nullUsernameReturnsInvalid() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest(null, "pass123"));

        assertEquals("INVALID", response.getAccountType());
    }

    @Test
    void blankPasswordReturnsInvalid() {
        CustomerUserRepository userRepo = mock(CustomerUserRepository.class);
        ApiUserRepository apiUserRepo = mock(ApiUserRepository.class);
        RoleRepository roleRepo = mock(RoleRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtUtil jwtUtil = mock(JwtUtil.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        CompanyRepository companyRepo = mock(CompanyRepository.class);

        AuthService service = new AuthService(userRepo, apiUserRepo, roleRepo, encoder, jwtUtil, customerRepo, companyRepo,
                mock(CompanyAssignment.class), mock(com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository.class),
                mock(SignInCodeService.class));

        AccountTypeResponse response = service.determineAccountType(
                new AccountTypeRequest("user1", "   "));

        assertEquals("INVALID", response.getAccountType());
    }
}
