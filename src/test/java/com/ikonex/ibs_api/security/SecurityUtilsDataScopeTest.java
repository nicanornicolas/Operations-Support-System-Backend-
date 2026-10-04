package com.ikonex.ibs_api.security;

import com.ikonex.ibs_api.security.SecurityUtils.DataScope;
import com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The single list/read scoping rule: who sees every company, one company, one station, or
 * nothing. Guards the tenancy invariant that only SYSADMIN is platform-wide.
 */
class SecurityUtilsDataScopeTest {

    private static final String BEDAK = "CMP-BDK-001";

    private void authenticate(String role, String company, String station) {
        var principal = UserPrincipal.builder().username("caller").role(role)
                .companyId(company).companyScope(company).stationId(station).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, "", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void unauthenticatedSeesNothing() {
        assertTrue(SecurityUtils.currentDataScope().isNone());
    }

    @Test
    void sysadminSeesAllCompaniesUntilOneIsSelected() {
        authenticate("SYSADMIN", null, null);
        assertTrue(SecurityUtils.isPlatformAdmin());
        assertTrue(SecurityUtils.currentDataScope().isAll());

        TenantContext.setCompanyCode(BEDAK);
        DataScope selected = SecurityUtils.currentDataScope();
        assertEquals(ScopeLevel.COMPANY, selected.level());
        assertEquals(BEDAK, selected.companyId());
    }

    @Test
    void companyAdminIsNeverPlatformWideUnderAnyLabel() {
        for (String label : List.of("01", "ADMIN", "COMPANY_ADMIN")) {
            authenticate(label, BEDAK, null);
            assertFalse(SecurityUtils.isPlatformAdmin(), label + " must not be a platform admin");
            DataScope scope = SecurityUtils.currentDataScope();
            assertEquals(ScopeLevel.COMPANY, scope.level(), label);
            assertEquals(BEDAK, scope.companyId(), label);
        }
    }

    @Test
    void companyAdminAndManagementSeeTheWholeCompanyEvenWithAStation() {
        for (String label : List.of("01", "02", "MANAGEMENT")) {
            authenticate(label, BEDAK, "STATION-001");
            DataScope scope = SecurityUtils.currentDataScope();
            assertEquals(ScopeLevel.COMPANY, scope.level(), label);
            assertNull(scope.stationId(), label);
        }
    }

    @Test
    void otherStaffAreLimitedToTheirStationOrElseTheirCompany() {
        authenticate("03", BEDAK, "STATION-001");
        DataScope station = SecurityUtils.currentDataScope();
        assertEquals(ScopeLevel.STATION, station.level());
        assertEquals("STATION-001", station.stationId());
        assertEquals(BEDAK, station.companyId());

        authenticate("03", BEDAK, null);
        assertEquals(ScopeLevel.COMPANY, SecurityUtils.currentDataScope().level());
    }

    @Test
    void accountWithoutCompanySeesNothing() {
        authenticate("01", null, null);
        assertTrue(SecurityUtils.currentDataScope().isNone());
        authenticate("03", " ", "STATION-001");
        assertTrue(SecurityUtils.currentDataScope().isNone());
    }

    @Test
    void investorNeverGetsACompanyStaffScope() {
        for (String label : List.of("04", "INVESTOR", "NETWORK_PARTNER")) {
            authenticate(label, BEDAK, null);
            assertTrue(SecurityUtils.currentDataScope().isNone(), label);
        }
    }

    @Test
    void aCompanySelectionByANonSysadminIsIgnored() {
        authenticate("01", BEDAK, null);
        TenantContext.setCompanyCode("CMP-ADR-001");   // only the SYSADMIN filter may set this
        assertEquals(BEDAK, SecurityUtils.currentDataScope().companyId());
    }
}
