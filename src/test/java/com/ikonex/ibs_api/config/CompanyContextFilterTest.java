package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantBindingResolver;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.platform.tenancy.TestTenantRunners;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CompanyContextFilterTest {

    private CompanyContextFilter filter;
    private TenantRegistry registry;
    private com.ikonex.ibs_api.platform.tenancy.AccountCompanyLookup accountCompanyLookup;
    private AuditLogService auditLogService;

    @BeforeEach
    void setUp() {
        CompanyRepository companies = mock(CompanyRepository.class);
        when(companies.findAll()).thenReturn(java.util.List.of(
                TestTenantRunners.company(UUID.randomUUID(), "CMP-ADR-001"),
                TestTenantRunners.company(UUID.randomUUID(), "CMP-BSM-001")));
        registry = new TenantRegistry(companies);
        registry.refresh();
        auditLogService = mock(AuditLogService.class);
        accountCompanyLookup = mock(com.ikonex.ibs_api.platform.tenancy.AccountCompanyLookup.class);
        filter = new CompanyContextFilter(new TenantBindingResolver(registry),
                new CompanyContextSwitchLog(auditLogService), accountCompanyLookup);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private void login(String role) {
        UserPrincipal principal = UserPrincipal.builder()
                .username("ctx-tester")
                .role(role)
                .companyScope(null)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, java.util.List.of()));
    }

    @Test
    void sysadminHeaderSetsTenantContextAndClearsIt() throws Exception {
        login("SYSADMIN");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CompanyContextFilter.HEADER_COMPANY_CONTEXT, "CMP-ADR-001");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertEquals("CMP-ADR-001", TenantContext.getCompanyCode()));
        assertNull(TenantContext.getCompanyCode());
    }

    @Test
    void sysadminAllOrAbsentClearsContext() throws Exception {
        login("SYSADMIN");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CompanyContextFilter.HEADER_COMPANY_CONTEXT, "ALL");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertNull(TenantContext.getCompanyCode()));

        MockHttpServletRequest absent = new MockHttpServletRequest();
        filter.doFilter(absent, new MockHttpServletResponse(), (req, res) ->
                assertNull(TenantContext.getCompanyCode()));
    }

    @Test
    void aCompanyAdministrationAddressBindsTheCompanyItNames() throws Exception {
        login("SYSADMIN");
        // selected in the switcher: ADR; the address names BSM
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/companies/CMP-BSM-001/payment-accounts");
        request.setRequestURI("/api/v1/companies/CMP-BSM-001/payment-accounts");
        request.addHeader(CompanyContextFilter.HEADER_COMPANY_CONTEXT, "CMP-ADR-001");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertEquals("CMP-BSM-001", TenantContext.getCompanyCode()));

        // and with "all companies" selected
        MockHttpServletRequest all = new MockHttpServletRequest("POST", "/api/v1/companies/CMP-BSM-001/payment-accounts");
        all.setRequestURI("/api/v1/companies/CMP-BSM-001/payment-accounts");
        filter.doFilter(all, new MockHttpServletResponse(), (req, res) ->
                assertEquals("CMP-BSM-001", TenantContext.getCompanyCode()));
    }

    @Test
    void anAddressThatNamesNoCompanyKeepsTheNormalSelection() throws Exception {
        login("SYSADMIN");
        for (String uri : new String[]{"/api/v1/companies/payment-readiness", "/api/v1/companies/NO-SUCH-CO/branding",
                "/api/v1/companies", "/api/v1/customers"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
            request.setRequestURI(uri);
            request.addHeader(CompanyContextFilter.HEADER_COMPANY_CONTEXT, "CMP-ADR-001");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, (req, res) ->
                    assertEquals("CMP-ADR-001", TenantContext.getCompanyCode()));
            assertEquals(200, response.getStatus());
        }
    }

    @Test
    void aCompanyAdminIsNeverMovedByTheAddress() throws Exception {
        UserPrincipal principal = UserPrincipal.builder().username("adr-admin").role("01")
                .companyId("CMP-ADR-001").companyScope("CMP-ADR-001").build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, java.util.List.of()));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/companies/CMP-BSM-001/payment-accounts");
        request.setRequestURI("/api/v1/companies/CMP-BSM-001/payment-accounts");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertEquals(registry.getId("CMP-ADR-001"),
                        com.ikonex.ibs_api.platform.tenancy.TenantContext.current().orElseThrow().tenantId()));
    }

    @Test
    void aStaffAccountAddressBindsThatAccountsCompany() throws Exception {
        login("SYSADMIN");
        when(accountCompanyLookup.companyCodeByUserId(41L)).thenReturn("CMP-BSM-001");
        when(accountCompanyLookup.companyCodeByUserId(42L)).thenReturn(null);   // an investor's login: no company

        MockHttpServletRequest withCompany = new MockHttpServletRequest("PUT", "/api/system-users/41/role");
        withCompany.setRequestURI("/api/system-users/41/role");
        filter.doFilter(withCompany, new MockHttpServletResponse(), (req, res) ->
                assertEquals("CMP-BSM-001", TenantContext.getCompanyCode()));

        MockHttpServletRequest noCompany = new MockHttpServletRequest("PUT", "/api/system-users/42/investor");
        noCompany.setRequestURI("/api/system-users/42/investor");
        filter.doFilter(noCompany, new MockHttpServletResponse(), (req, res) ->
                assertEquals(com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope.PLATFORM,
                        com.ikonex.ibs_api.platform.tenancy.TenantContext.current().orElseThrow().scope()));
    }

    @Test
    void sysadminCookieSetsTenantContext() throws Exception {
        login("SYSADMIN");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(CompanyContextFilter.COOKIE_COMPANY_CONTEXT, "CMP-BSM-001"));
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertEquals("CMP-BSM-001", TenantContext.getCompanyCode()));
    }

    @Test
    void role01HeaderIsIgnored() throws Exception {
        login("01");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CompanyContextFilter.HEADER_COMPANY_CONTEXT, "CMP-ADR-001");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                assertNull(TenantContext.getCompanyCode()));
        assertNull(TenantContext.getCompanyCode());
    }

    @Test
    void everySignedInCallerIsBoundForTheRequestAndUnboundAfterwards() throws Exception {
        login("01");
        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (req, res) ->
                assertEquals(Scope.TENANT,
                        com.ikonex.ibs_api.platform.tenancy.TenantContext.current().orElseThrow().scope()));
        assertEquals(java.util.Optional.empty(), com.ikonex.ibs_api.platform.tenancy.TenantContext.current());

        login("SYSADMIN");
        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (req, res) ->
                assertEquals(Scope.PLATFORM,
                        com.ikonex.ibs_api.platform.tenancy.TenantContext.current().orElseThrow().scope()));
    }

    @Test
    void anonymousRequestIsNotBound() throws Exception {
        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (req, res) ->
                assertEquals(java.util.Optional.empty(),
                        com.ikonex.ibs_api.platform.tenancy.TenantContext.current()));
    }

    @Test
    void sysadminSelectingAnUnknownCompanyIsRefused() throws Exception {
        login("SYSADMIN");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CompanyContextFilter.HEADER_COMPANY_CONTEXT, "CMP-XXX-001");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> fail("an unknown company must not reach the endpoint"));
        assertEquals(400, response.getStatus());
        assertTrue(response.getContentAsString().contains(CompanyContextFilter.ERROR_UNKNOWN_COMPANY));
        assertNull(TenantContext.getCompanyCode());
    }

    @Test
    void eachChangeOfSelectionIsRecordedOnce() throws Exception {
        login("SYSADMIN");
        for (String selection : new String[] {"ALL", "CMP-ADR-001", "cmp-adr-001", "CMP-BSM-001", "ALL"}) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader(CompanyContextFilter.HEADER_COMPANY_CONTEXT, selection);
            filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> { });
        }
        // ALL -> ADR, ADR -> BSM, BSM -> ALL; repeating a selection is not a switch
        verify(auditLogService, times(3)).logPlatform(eq("ctx-tester"), eq("PLATFORM"), eq("COMPANY_CONTEXT"),
                eq("SWITCH"), anyString(), any());
        verify(auditLogService).logPlatform(eq("ctx-tester"), any(), any(), any(),
                eq("Company view changed from CMP-ADR-001 to CMP-BSM-001"), any());
    }
}
