package com.ikonex.ibs_api.domain.investor.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.investor.service.InvestorService;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T-53 (RB-5.1): /revenue is scoped to the caller — platform (SYSADMIN), own company
 * (01/02/03), or own investor scope (04) — and fails closed, never widening.
 */
class InvestorControllerScopeTest {

    private final InvestorService service = mock(InvestorService.class);
    private final InvestorController controller = new InvestorController(service,
            mock(com.ikonex.ibs_api.domain.investor.service.InvestorRouterViewService.class),
            mock(com.ikonex.ibs_api.domain.investor.service.InvestorPortfolioService.class),
            mock(com.ikonex.ibs_api.domain.investor.service.InvestorStatementPdfService.class),
            mock(com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.class));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private void authenticate(String role, String companyScope, String stationId, UUID investorScope) {
        var principal = UserPrincipal.builder()
                .username("caller").role(role)
                .companyScope(companyScope).companyId(companyScope).stationId(stationId)
                .investorScope(investorScope).build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, "", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void role04WithoutScopeFailsClosedWith404() {
        authenticate("04", null, null, null);

        ApiException error = assertThrows(ApiException.class, () -> controller.getRevenueSummary(null, null, null));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(service, never()).getRevenueSummary(any(), any(), any());
    }

    @Test
    void role04IsPinnedToItsOwnScopeAndIgnoresRequestedIds() {
        UUID own = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        authenticate("04", null, null, own);
        when(service.getRevenueSummary(isNull(), eq(own), any(YearMonth.class))).thenReturn(null);

        controller.getRevenueSummary("other-company", other, "2026-09");

        verify(service).getRevenueSummary(isNull(), eq(own), any(YearMonth.class));
        verify(service, never()).getRevenueSummary(any(), eq(other), any(YearMonth.class));
    }

    @Test
    void platformAdminSeesAllWhenNoCompanySelected() {
        authenticate("SYSADMIN", null, null, null);
        when(service.getRevenueSummary(isNull(), isNull(), any(YearMonth.class))).thenReturn(null);

        controller.getRevenueSummary(null, null, "2026-09");

        verify(service).getRevenueSummary(isNull(), isNull(), any(YearMonth.class));
    }

    @Test
    void platformAdminCanFilterByCompanyAndInvestor() {
        UUID investor = UUID.randomUUID();
        authenticate("SYSADMIN", null, null, null);
        when(service.getRevenueSummary(eq("cmp-x"), eq(investor), any(YearMonth.class))).thenReturn(null);

        controller.getRevenueSummary("cmp-x", investor, "2026-09");

        verify(service).getRevenueSummary(eq("cmp-x"), eq(investor), any(YearMonth.class));
    }

    @Test
    void companyAdminIsScopedToOwnCompany() {
        authenticate("01", "company-a", null, null);
        when(service.getRevenueSummary(eq("company-a"), isNull(), any(YearMonth.class))).thenReturn(null);

        controller.getRevenueSummary(null, null, "2026-09");

        verify(service).getRevenueSummary(eq("company-a"), isNull(), any(YearMonth.class));
    }

    @Test
    void companyAdminRefusesForeignCompany() {
        authenticate("01", "company-a", null, null);

        ApiException error = assertThrows(ApiException.class,
                () -> controller.getRevenueSummary("company-b", null, "2026-09"));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        verify(service, never()).getRevenueSummary(anyString(), any(), any());
    }

    @Test
    void managementAndStationStaffResolveToTheirCompany() {
        authenticate("02", "company-a", null, null);
        when(service.getRevenueSummary(eq("company-a"), isNull(), any(YearMonth.class))).thenReturn(null);
        controller.getRevenueSummary(null, null, "2026-09");
        verify(service).getRevenueSummary(eq("company-a"), isNull(), any(YearMonth.class));

        SecurityContextHolder.clearContext();
        authenticate("03", "company-a", "station-1", null);
        when(service.getRevenueSummary(eq("company-a"), isNull(), any(YearMonth.class))).thenReturn(null);
        controller.getRevenueSummary(null, null, "2026-09");
        verify(service, org.mockito.Mockito.times(2)).getRevenueSummary(eq("company-a"), isNull(), any(YearMonth.class));
    }

    @Test
    void companyRoleWithoutCompanyFailsClosed() {
        authenticate("03", null, null, null);

        ApiException error = assertThrows(ApiException.class, () -> controller.getRevenueSummary(null, null, null));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
    }
}
