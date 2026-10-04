package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.dto.UserResponse;
import com.ikonex.ibs_api.systemsetup.entity.Role;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import com.ikonex.ibs_api.systemsetup.repository.SystemUserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RB-1.5 — role-member reads are scoped to the caller and fail closed: a caller with no
 * data scope sees an empty list, never the all-companies {@code findByRole} branch.
 */
class RoleServiceScopeTest {

    private final RoleRepository roleRepository = mock(RoleRepository.class);
    private final SystemUserRepository userRepository = mock(SystemUserRepository.class);
    private RoleService service;

    @BeforeEach
    void setUp() {
        service = new RoleService(roleRepository,
                mock(com.ikonex.ibs_api.security.permission.RbacCacheEvictor.class));
        ReflectionTestUtils.setField(service, "userRepository", userRepository);
        when(roleRepository.findByRoleCode("03"))
                .thenReturn(Optional.of(Role.builder().idxno(3L).roleCode("03").name("Finance Manager").build()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void companyAdminSeesOnlyItsCompany() {
        setPrincipal("admin01", "01", null, "CMP-A");
        when(userRepository.findByRoleAndCompanyId("03", "CMP-A")).thenReturn(List.of(user("a")));

        List<UserResponse> users = service.getUsersByRoleCode("FINANCE_MANAGER");

        assertEquals(1, users.size());
        verify(userRepository).findByRoleAndCompanyId("03", "CMP-A");
        verify(userRepository, never()).findByRole(anyString());
    }

    @Test
    void stationStaffScopesToStationAndCompany() {
        setPrincipal("staff03", "03", "st1", "CMP-A");
        when(userRepository.findByRoleAndStationIdAndCompanyId("03", "st1", "CMP-A"))
                .thenReturn(List.of(user("a")));

        assertEquals(1, service.getUsersByRoleCode("03").size());
        verify(userRepository).findByRoleAndStationIdAndCompanyId("03", "st1", "CMP-A");
    }

    @Test
    void callerWithoutCompanyScopeSeesNothing() {
        setPrincipal("nomad", "03", null, null);

        assertTrue(service.getUsersByRoleCode("03").isEmpty());
        verify(userRepository, never()).findByRole(anyString());
        verify(userRepository, never()).findByRoleAndCompanyId(anyString(), anyString());
    }

    @Test
    void sysadminWithNoSelectedTenantSeesAllCompanies() {
        setPrincipal("root", "SYSADMIN", null, null);
        when(userRepository.findByRole("03")).thenReturn(List.of(user("a"), user("b")));

        assertEquals(2, service.getUsersByRoleCode("03").size());
        verify(userRepository).findByRole("03");
    }

    @Test
    void unknownRoleLabelReturnsEmptyWithoutLookup() {
        setPrincipal("root", "SYSADMIN", null, null);

        assertTrue(service.getUsersByRoleCode("NOT_A_ROLE").isEmpty());
        verify(userRepository, never()).findByRole(anyString());
    }

    private void setPrincipal(String username, String role, String stationId, String companyId) {
        UserPrincipal principal = UserPrincipal.builder()
                .username(username).role(role)
                .stationId(stationId).companyId(companyId).companyScope(companyId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private static CustomerUser user(String username) {
        return CustomerUser.builder().username(username).isActive(true).build();
    }
}
