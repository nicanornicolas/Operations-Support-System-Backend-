package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Track 2 RLS — fail-closed list scoping (L1) and authorize-on-use for
 * idxno-keyed customer access (L2). Platform admins (SYSADMIN/ADMIN) bypass;
 * company admins and staff are enforced against the effective company scope.
 */
class CustomerServiceRlsTest {

    private CustomerUserRepository customerUserRepository;
    private SubscriberRepository subscriberRepository;
    private CustomerService customerService;

    @BeforeEach
    void setUp() {
        customerUserRepository = mock(CustomerUserRepository.class);
        subscriberRepository = mock(SubscriberRepository.class);
        customerService = new CustomerService(
                customerUserRepository,
                subscriberRepository,
                mock(PasswordEncoder.class),
                mock(RadiusUserService.class),
                mock(CompanyAssignment.class),
                mock(com.ikonex.ibs_api.customer.repository.PppoeAccountRepository.class),
                mock(com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository.class),
                mock(com.ikonex.ibs_api.customer.repository.PppoePackageRepository.class),
                mock(com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository.class),
                mock(SubscriptionService.class));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void listReturnsEmptyPageForNonAdminWithoutClaims() {
        setPrincipal("staff03", "03", null, null);
        Page<com.ikonex.ibs_api.customer.dto.CustomerResponse> result = customerService.getAll(0, 10);
        assertFalse(result.hasContent());
        verify(customerUserRepository, never()).findAll(any(PageRequest.class));
    }

    @Test
    void listScopesToStationAndCompanyForNonAdmin() {
        setPrincipal("staff03", "03", "st1", "CMP-A");
        CustomerUser customer = customer("cust-a", "CMP-A", "st1");
        when(customerUserRepository.findByRoleAndStationIdAndCompanyId(
                any(String.class), eq("st1"), eq("CMP-A"), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(customer)));
        Page<com.ikonex.ibs_api.customer.dto.CustomerResponse> result = customerService.getAll(0, 10);
        assertTrue(result.hasContent());
        assertEquals("cust-a", result.getContent().get(0).getUsername());
    }

    @Test
    void getByIdForOtherCompanyIsForbidden() {
        setPrincipal("staff03", "03", "st1", "CMP-A");
        CustomerUser foreign = customer("cust-x", "CMP-B", "st9");
        when(customerUserRepository.findById(99L)).thenReturn(Optional.of(foreign));
        ApiException ex = assertThrows(ApiException.class, () -> customerService.getById(99L));
        assertEquals(org.springframework.http.HttpStatus.FORBIDDEN, ex.getStatus());
    }

    @Test
    void getByIdOwnCompanySucceeds() {
        setPrincipal("staff03", "03", "st1", "CMP-A");
        CustomerUser own = customer("cust-a", "CMP-A", "st1");
        own.setIdxno(55L);
        when(customerUserRepository.findById(55L)).thenReturn(Optional.of(own));
        var response = customerService.getById(55L);
        assertEquals("cust-a", response.getUsername());
    }

    @Test
    void getByIdCrossStationIsForbiddenEvenForSameCompany() {
        setPrincipal("staff03", "03", "st1", "CMP-A");
        CustomerUser otherStation = customer("cust-c", "CMP-A", "st2");
        when(customerUserRepository.findById(7L)).thenReturn(Optional.of(otherStation));
        ApiException ex = assertThrows(ApiException.class, () -> customerService.getById(7L));
        assertEquals(org.springframework.http.HttpStatus.FORBIDDEN, ex.getStatus());
    }

    @Test
    void sysadminBypassesTenantChecks() {
        setPrincipal("root", "SYSADMIN", null, null);
        CustomerUser foreign = customer("cust-x", "CMP-B", "st9");
        foreign.setIdxno(42L);
        when(customerUserRepository.findById(42L)).thenReturn(Optional.of(foreign));
        var response = customerService.getById(42L);
        assertEquals("cust-x", response.getUsername());
    }

    @Test
    void companyAdmin01IsScopedToItsOwnCompany() {
        setPrincipal("admin01", "01", null, "CMP-B");

        CustomerUser own = customer("cust-b", "CMP-B", "st9");
        own.setIdxno(43L);
        when(customerUserRepository.findById(43L)).thenReturn(Optional.of(own));
        assertEquals("cust-b", customerService.getById(43L).getUsername());

        CustomerUser foreign = customer("cust-x", "CMP-C", "st9");
        foreign.setIdxno(44L);
        when(customerUserRepository.findById(44L)).thenReturn(Optional.of(foreign));
        ApiException ex = assertThrows(ApiException.class, () -> customerService.getById(44L));
        assertEquals(org.springframework.http.HttpStatus.FORBIDDEN, ex.getStatus());
    }

    private void setPrincipal(String username, String role, String stationId, String companyId) {
        UserPrincipal principal = UserPrincipal.builder()
                .username(username)
                .role(role)
                .stationId(stationId)
                .companyId(companyId)
                .companyScope(companyId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private static CustomerUser customer(String username, String companyId, String stationId) {
        return CustomerUser.builder()
                .username(username)
                .firstname("Test")
                .phoneNumber("0700000000")
                .companyId(companyId)
                .stationId(stationId)
                .isActive(true)
                .build();
    }
}