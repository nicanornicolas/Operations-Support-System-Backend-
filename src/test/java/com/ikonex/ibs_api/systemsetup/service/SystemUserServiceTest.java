package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import com.ikonex.ibs_api.systemsetup.repository.UsersRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.List;
import com.ikonex.ibs_api.systemsetup.entity.Role;

@ExtendWith(MockitoExtension.class)
class SystemUserServiceTest {
    @Mock UsersRepository users;
    @Mock RoleRepository roles;
    @Mock com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository assignableRoles;
    @Mock CompanyAssignment companyAssignment;
    @Mock com.ikonex.ibs_api.domain.investor.repository.InvestorRepository investorRepository;
    @Mock PasswordEncoder passwordEncoder;
    SystemUserService service;

    @BeforeEach void setUp() { service = new SystemUserService(users, roles, assignableRoles, companyAssignment, investorRepository, passwordEncoder); }

    @Test void duplicateUsernameReturnsConflictBeforeCreating() {
        when(users.existsByUsername("jane.doe")).thenReturn(true);
        var request = new com.ikonex.ibs_api.systemsetup.dto.CreateSystemUserRequest();
        request.setUsername("jane.doe");
        var error = assertThrows(CodedApiException.class, () -> service.createUser(request));
        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals("USERNAME_ALREADY_EXISTS", error.getCode());
        verify(users, never()).save(any());
    }

    @Test void duplicateEmailAndPhoneUseStableCodes() {
        var emailRequest = request("company-a", null); emailRequest.setEmail("jane@example.test");
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(users.existsByEmail("jane@example.test")).thenReturn(true);
        assertEquals("EMAIL_ALREADY_EXISTS", assertThrows(CodedApiException.class, () -> service.createUser(emailRequest)).getCode());

        reset(users);
        var phoneRequest = request("company-a", null); phoneRequest.setPhoneNumber("+254712345678");
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(users.existsByPhoneNumber("+254712345678")).thenReturn(true);
        assertEquals("PHONE_ALREADY_EXISTS", assertThrows(CodedApiException.class, () -> service.createUser(phoneRequest)).getCode());
    }

    private void authenticate(String role, String company, String station) {
        var principal = UserPrincipal.builder().username("caller").role(role).companyId(company).companyScope(company).stationId(station).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, "", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private com.ikonex.ibs_api.systemsetup.dto.CreateSystemUserRequest request(String company, String station) {
        var request = new com.ikonex.ibs_api.systemsetup.dto.CreateSystemUserRequest();
        request.setUsername("target.user"); request.setPassword("ChangeMe123!secure"); request.setFname("Target");
        request.setRole("NETWORK_PARTNER"); request.setCompanyId(company); request.setStationId(station);
        return request;
    }

    @org.junit.jupiter.api.AfterEach void clearSecurity() { SecurityContextHolder.clearContext(); com.ikonex.ibs_api.security.context.TenantContext.clear(); }

    @Test void adminCanCreateFinanceOfficerAliasAsCanonical03Role() {
        authenticate("ADMIN", "company-a", null);
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(roles.findByRoleCode("03")).thenReturn(Optional.of(Role.builder().roleCode("03").name("Finance Manager").build()));
        when(assignableRoles.isAssignable("ADMIN", "03")).thenReturn(true);
        when(companyAssignment.resolveForNewRecord("company-a")).thenReturn("company-a");
        when(passwordEncoder.encode(anyString())).thenReturn("encoded");
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var financeOfficerRequest = request("company-a", null);
        financeOfficerRequest.setRole("FINANCE_OFFICER");
        var result = service.createUser(financeOfficerRequest);
        assertEquals("03", result.getRole());
        verify(roles).findByRoleCode("03");
        verify(users).save(argThat(user -> "03".equals(user.getRole())));
    }

    @Test void staffCreateRejectsCustomerRoleWithStableCode() {
        authenticate("SYSADMIN", null, null);
        when(users.existsByUsername(anyString())).thenReturn(false);
        var customerRequest = request("company-a", null);
        customerRequest.setRole("CUSTOMER");

        CodedApiException error = assertThrows(CodedApiException.class, () -> service.createUser(customerRequest));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        assertEquals("ROLE_ELEVATION_FORBIDDEN", error.getCode());
        verify(roles, never()).findByRoleCode("05");
        verify(users, never()).save(any());
    }

    @Test void adminCannotCreateAnotherAdmin() {
        authenticate("ADMIN", "company-a", null);
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(roles.findByRoleCode("01")).thenReturn(Optional.of(Role.builder().roleCode("01").name("Admin").build()));
        when(companyAssignment.resolveForNewRecord("company-a")).thenReturn("company-a");
        var request = request("company-a", null);
        request.setRole("ADMIN");
        CodedApiException error = assertThrows(CodedApiException.class, () -> service.createUser(request));
        assertEquals("ROLE_ELEVATION_FORBIDDEN", error.getCode());
        verify(users, never()).save(any());
    }

    @Test void createBlocksCrossCompanyAssignment() {
        authenticate("03", "company-a", "station-a");
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(roles.findByRoleCode("04")).thenReturn(Optional.of(Role.builder().roleCode("04").name("Network Partner").build()));
        when(companyAssignment.resolveForNewRecord("company-b")).thenReturn("company-b");
        CodedApiException error = assertThrows(CodedApiException.class, () -> service.createUser(request("company-b", "station-a")));
        assertEquals("CROSS_COMPANY_FORBIDDEN", error.getCode());
        verify(users, never()).save(any());
    }

    @Test void createBlocksCrossStationAssignment() {
        authenticate("03", "company-a", "station-a");
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(roles.findByRoleCode("04")).thenReturn(Optional.of(Role.builder().roleCode("04").name("Network Partner").build()));
        when(companyAssignment.resolveForNewRecord("company-a")).thenReturn("company-a");
        CodedApiException error = assertThrows(CodedApiException.class, () -> service.createUser(request("company-a", "station-b")));
        assertEquals("STATION_BOUNDARY", error.getCode());
        verify(users, never()).save(any());
    }

    @Test void listRejectsInvestorBeforeRepositoryEnumeration() {
        authenticate("04", "company-a", null);
        assertEquals("ACCESS_DENIED", assertThrows(CodedApiException.class, () -> service.listUsers(null, null, null, 0, 20)).getCode());
        verifyNoInteractions(users);
    }

    @Test void missingUserReturnsNotFound() {
        authenticate("SYSADMIN", null, null);
        when(users.findById(999L)).thenReturn(Optional.empty());
        var error = assertThrows(ApiException.class, () -> service.getUser(999L));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        assertEquals("ENTITY_NOT_FOUND", ((CodedApiException) error).getCode());
    }

    @Test void platformAdminCanReadForeignCompanyUserConsistentWithGlobalListScope() {
        // D-RB4: SYSADMIN is the only platform role. "ADMIN" is the company admin's alias (01).
        authenticate("SYSADMIN", null, null);
        CustomerUser target = new CustomerUser();
        target.setIdxno(44L); target.setUsername("foreign.user"); target.setRole("03");
        target.setCompanyId("company-b"); target.setStationId("station-b");
        when(users.findById(44L)).thenReturn(Optional.of(target));
        when(roles.findByRoleCode("03")).thenReturn(Optional.of(Role.builder().roleCode("03").name("Finance Manager").build()));
        assertEquals("foreign.user", service.getUser(44L).getUsername());
    }

    @Test void companyAdminCannotReadForeignCompanyUser() {
        authenticate("ADMIN", "company-a", null);
        CustomerUser target = new CustomerUser();
        target.setIdxno(45L); target.setUsername("foreign.user"); target.setRole("03");
        target.setCompanyId("company-b"); target.setStationId("station-b");
        when(users.findById(45L)).thenReturn(Optional.of(target));
        assertThrows(RuntimeException.class, () -> service.getUser(45L));
    }

    @Test void selectedCompanyScopeBlocksPlatformAdminItemReadOutsideSelection() {
        authenticate("SYSADMIN", null, null);
        com.ikonex.ibs_api.security.context.TenantContext.setCompanyCode("company-a");
        CustomerUser target = new CustomerUser();
        target.setIdxno(45L); target.setUsername("foreign.user"); target.setRole("03");
        target.setCompanyId("company-b"); target.setStationId("station-b");
        when(users.findById(45L)).thenReturn(Optional.of(target));
        CodedApiException error = assertThrows(CodedApiException.class, () -> service.getUser(45L));
        assertEquals("CROSS_COMPANY_FORBIDDEN", error.getCode());
    }

    @Test void createInvestorPersistsValidatedInvestorId() {
        authenticate("SYSADMIN", null, null);
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(roles.findByRoleCode("04")).thenReturn(Optional.of(Role.builder().roleCode("04").name("Network Partner").build()));
        when(assignableRoles.isAssignable("SYSADMIN", "04")).thenReturn(true);
        when(companyAssignment.resolveForNewRecord("company-a")).thenReturn("company-a");
        when(passwordEncoder.encode(anyString())).thenReturn("encoded");
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        java.util.UUID investorId = java.util.UUID.randomUUID();
        when(investorRepository.existsByIdAndStatus(investorId, "ACTIVE")).thenReturn(true);
        var investorRequest = request("company-a", null);
        investorRequest.setRole("NETWORK_PARTNER");
        investorRequest.setInvestorId(investorId);

        var result = service.createUser(investorRequest);

        assertEquals("04", result.getRole());
        assertEquals(investorId, result.getInvestorId());
    }

    @Test void createInvestorRequiresInvestorId() {
        authenticate("SYSADMIN", null, null);
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(roles.findByRoleCode("04")).thenReturn(Optional.of(Role.builder().roleCode("04").name("Network Partner").build()));
        when(assignableRoles.isAssignable("SYSADMIN", "04")).thenReturn(true);
        when(companyAssignment.resolveForNewRecord("company-a")).thenReturn("company-a");
        var investorRequest = request("company-a", null);
        investorRequest.setRole("NETWORK_PARTNER");

        ApiException error = assertThrows(ApiException.class, () -> service.createUser(investorRequest));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        verify(users, never()).save(any());
    }

    @Test void createInvestorAllowsNoCompanyForSysadmin() {
        authenticate("SYSADMIN", null, null);
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(roles.findByRoleCode("04")).thenReturn(Optional.of(Role.builder().roleCode("04").name("Network Partner").build()));
        when(assignableRoles.isAssignable("SYSADMIN", "04")).thenReturn(true);
        when(passwordEncoder.encode(anyString())).thenReturn("encoded");
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        java.util.UUID investorId = java.util.UUID.randomUUID();
        when(investorRepository.existsByIdAndStatus(investorId, "ACTIVE")).thenReturn(true);
        var investorRequest = request(null, null);
        investorRequest.setRole("NETWORK_PARTNER");
        investorRequest.setInvestorId(investorId);

        var result = service.createUser(investorRequest);

        assertEquals("04", result.getRole());
        assertNull(result.getCompanyId());
        assertEquals(investorId, result.getInvestorId());
        verify(companyAssignment, never()).resolveForNewRecord(any());
    }

    @Test void createRejectsInvestorLinkageOnNonInvestorRole() {
        authenticate("SYSADMIN", null, null);
        when(users.existsByUsername(anyString())).thenReturn(false);
        when(roles.findByRoleCode("02")).thenReturn(Optional.of(Role.builder().roleCode("02").name("Management").build()));
        when(assignableRoles.isAssignable("SYSADMIN", "02")).thenReturn(true);
        when(companyAssignment.resolveForNewRecord("company-a")).thenReturn("company-a");
        var managementRequest = request("company-a", null);
        managementRequest.setRole("MANAGEMENT");
        managementRequest.setInvestorId(java.util.UUID.randomUUID());

        CodedApiException error = assertThrows(CodedApiException.class, () -> service.createUser(managementRequest));

        assertEquals("ROLE_ELEVATION_FORBIDDEN", error.getCode());
        verify(users, never()).save(any());
    }

    @Test void anAccountThatLeavesTheInvestorRoleLosesItsInvestorLink() {
        authenticate("SYSADMIN", null, null);
        var user = new com.ikonex.ibs_api.customer.entity.CustomerUser();
        user.setRole("04");
        user.setInvestorId(java.util.UUID.randomUUID());
        when(users.findById(7L)).thenReturn(Optional.of(user));
        when(roles.findByRoleCode("03")).thenReturn(Optional.of(Role.builder().roleCode("03").name("Finance Manager").build()));
        when(assignableRoles.isAssignable(anyString(), anyString())).thenReturn(true);
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.assignRole(7L, com.ikonex.ibs_api.systemsetup.dto.AssignRoleRequest.builder().roleCode("03").build());

        assertEquals("03", result.getRole());
        org.junit.jupiter.api.Assertions.assertNull(user.getInvestorId());
    }

    @Test void theRoleChangeRequestAcceptsBothFieldNames() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        assertEquals("04", mapper.readValue("{\"roleCode\":\"04\"}", com.ikonex.ibs_api.systemsetup.dto.AssignRoleRequest.class).getRoleCode());
        assertEquals("04", mapper.readValue("{\"role\":\"04\"}", com.ikonex.ibs_api.systemsetup.dto.AssignRoleRequest.class).getRoleCode());
    }
}
