package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantBindingResolver;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CompanyContextFilterTest {

    private CompanyContextFilter filter;

    @BeforeEach
    void setUp() {
        // empty registry: these tests cover the selected-company code, not company ids
        filter = new CompanyContextFilter(new TenantBindingResolver(
                new TenantRegistry(org.mockito.Mockito.mock(CompanyRepository.class))));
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
}
