package com.ikonex.ibs_api.domain.investor.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAgreementView;
import com.ikonex.ibs_api.domain.investor.dto.InvestorBillingSnapshotView;
import com.ikonex.ibs_api.domain.investor.dto.InvestorPortfolio;
import com.ikonex.ibs_api.domain.investor.dto.InvestorRevenueSummaryResponse;
import com.ikonex.ibs_api.domain.investor.dto.InvestorRouterListItem;
import com.ikonex.ibs_api.domain.investor.service.InvestorRouterViewService;
import com.ikonex.ibs_api.domain.investor.service.InvestorService;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Revenue / investor read surface.
 *
 * <p>RB-5.1 scope model for {@code /revenue}:
 * <ul>
 *   <li>SYSADMIN — platform (all companies), the dashboard-selected company, or
 *       {@code ?companyId=}; optional {@code ?investorId=} narrows further.</li>
 *   <li>COMPANY_ADMIN (01), MANAGEMENT (02), STAFF (03) — their own company only;
 *       a foreign {@code ?companyId=} is refused.</li>
 *   <li>INVESTOR (04) — pinned to its own investor scope (its routers); supplied ids ignored.</li>
 * </ul>
 *
 * <p>{@code /agreements} and {@code /billing-snapshots} are SYSADMIN-only;
 * {@code /routers} is SYSADMIN/04. Tenant/investor scope is enforced here.
 */
@RestController
@RequestMapping("/api/v1/investor")
@RequiredArgsConstructor
@Slf4j
public class InvestorController {

    private final InvestorService investorService;
    private final InvestorRouterViewService routerViewService;
    private final com.ikonex.ibs_api.domain.investor.service.InvestorPortfolioService portfolioService;
    private final com.ikonex.ibs_api.domain.investor.service.InvestorStatementPdfService statementPdf;
    private final com.ikonex.ibs_api.domain.investor.service.InvestorMessageService messageService;

    /** Effective revenue scope: nullable company (platform/company) and investor (narrowing). */
    record RevenueScope(String companyId, UUID investorId) {
    }

    /**
     * Resolve the effective revenue scope for the caller. Fail closed: a company role with
     * no company, or an investor with no linked scope, is refused rather than widened.
     */
    private RevenueScope resolveRevenueScope(String requestedCompanyId, UUID requestedInvestorId) {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        if (user == null) {
            throw new ApiException("Not authenticated", HttpStatus.UNAUTHORIZED);
        }
        if (SecurityUtils.isPlatformAdmin(user)) {
            String company = requestedCompanyId != null && !requestedCompanyId.isBlank()
                    ? requestedCompanyId.trim()
                    : TenantContext.getCompanyCode();
            return new RevenueScope(company, requestedInvestorId);
        }
        if (SecurityUtils.ROLE_INVESTOR.equals(user.getRole())) {
            UUID scope = user.getInvestorScope();
            if (scope == null) {
                throw new ApiException("Investor scope is not linked to this account", HttpStatus.NOT_FOUND);
            }
            return new RevenueScope(null, scope);
        }
        SecurityUtils.DataScope dataScope = SecurityUtils.currentDataScope();
        String company = dataScope.companyId();
        if (company == null || company.isBlank()) {
            throw new ApiException("Account is not linked to a company", HttpStatus.NOT_FOUND);
        }
        if (requestedCompanyId != null && !requestedCompanyId.isBlank() && !company.equals(requestedCompanyId.trim())) {
            throw new ApiException("Cannot read another company's revenue", HttpStatus.FORBIDDEN);
        }
        return new RevenueScope(company, requestedInvestorId);
    }

    /**
     * Resolve a single investor scope for the SYSADMIN/04 endpoints. Platform admin may
     * read any investor by passing {@code investorId}; role-04 is pinned to its own scope.
     */
    private UUID resolveInvestorId(UUID requested) {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        UUID scope = user != null ? user.getInvestorScope() : null;
        if (SecurityUtils.isPlatformAdmin()) {
            return requested != null ? requested : scope;
        }
        return scope;
    }

    @GetMapping("/revenue")
    @PreAuthorize("hasAnyRole('SYSADMIN','01','02','03','04')")
    @RequiresPermission(menu = "MENU-FINANCE-INVESTOR", action = Action.VIEW)
    public ResponseEntity<InvestorRevenueSummaryResponse> getRevenueSummary(
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) UUID investorId,
            @RequestParam(required = false) String period) {

        RevenueScope scope = resolveRevenueScope(companyId, investorId);
        YearMonth targetMonth = period != null ? YearMonth.parse(period) : YearMonth.now();
        log.info("Revenue summary requested scope company={} investor={} period={}",
                scope.companyId(), scope.investorId(), targetMonth);

        return ResponseEntity.ok(investorService.getRevenueSummary(scope.companyId(), scope.investorId(), targetMonth));
    }

    /** Month-end statements. An investor reads their own; a SYSADMIN any investor's. */
    @GetMapping("/billing-snapshots")
    @PreAuthorize("hasAnyRole('SYSADMIN','04')")
    @RequiresPermission(menu = "MENU-FINANCE-INVESTOR", action = Action.VIEW)
    public ResponseEntity<List<InvestorBillingSnapshotView>> getBillingSnapshots(
            @RequestParam(required = false) UUID investorId) {

        UUID effectiveInvestorId = resolveInvestorId(investorId);
        if (effectiveInvestorId == null) {
            return ResponseEntity.notFound().build();
        }
        log.info("Billing snapshots requested for investor: {}", effectiveInvestorId);
        return ResponseEntity.ok(investorService.getBillingSnapshots(effectiveInvestorId));
    }

    /** Agreements. An investor reads their own; a SYSADMIN any investor's. */
    @GetMapping("/agreements")
    @PreAuthorize("hasAnyRole('SYSADMIN','04')")
    @RequiresPermission(menu = "MENU-FINANCE-INVESTOR", action = Action.VIEW)
    public ResponseEntity<List<InvestorAgreementView>> getAgreements(
            @RequestParam(required = false) UUID investorId) {

        UUID effectiveInvestorId = resolveInvestorId(investorId);
        if (effectiveInvestorId == null) {
            return ResponseEntity.notFound().build();
        }
        log.info("Agreements requested for investor: {}", effectiveInvestorId);
        return ResponseEntity.ok(investorService.getAgreements(effectiveInvestorId));
    }

    /**
     * The signed-in investor's month: their routers, what each took in and what was credited
     * to them, the system fee, what they have paid, and their agreements. Always their own.
     */
    /** One of the signed-in investor's month-end statements, as a PDF. */
    @GetMapping("/statements/{statementId}/pdf")
    @PreAuthorize("hasRole('04')")
    @RequiresPermission(menu = "MENU-FINANCE-INVESTOR", action = Action.VIEW)
    public ResponseEntity<byte[]> getStatementPdf(@PathVariable UUID statementId) {
        return InvestorRegistryController.pdf(statementPdf.pdf(statementId,
                new com.ikonex.ibs_api.domain.investor.service.InvestorStatementPdfService.Viewer(ownScope(), null)));
    }

    /** The messages the platform has sent the signed-in investor, newest first. */
    @GetMapping("/messages")
    @PreAuthorize("hasRole('04')")
    @RequiresPermission(menu = "MENU-FINANCE-INVESTOR", action = Action.VIEW)
    public ResponseEntity<List<com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.Sent>> getMessages() {
        return ResponseEntity.ok(messageService.history(ownScope()));
    }

    private static UUID ownScope() {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        UUID scope = user == null ? null : user.getInvestorScope();
        if (scope == null) {
            throw new ApiException("Investor scope is not linked to this account", HttpStatus.NOT_FOUND);
        }
        return scope;
    }

    @GetMapping("/portfolio")
    @PreAuthorize("hasRole('04')")
    @RequiresPermission(menu = "MENU-FINANCE-INVESTOR", action = Action.VIEW)
    public ResponseEntity<InvestorPortfolio> getPortfolio(@RequestParam(required = false) String period) {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        UUID scope = user == null ? null : user.getInvestorScope();
        if (scope == null) {
            throw new ApiException("Investor scope is not linked to this account", HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok(portfolioService.portfolio(scope, null, parsePeriod(period), false));
    }

    /** {@code 2026-10}; the current month (Nairobi time) when absent. */
    static YearMonth parsePeriod(String period) {
        if (period == null || period.isBlank()) {
            return YearMonth.now(java.time.ZoneId.of("Africa/Nairobi"));
        }
        try {
            return YearMonth.parse(period.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new ApiException("period must look like 2026-10", HttpStatus.BAD_REQUEST);
        }
    }

    @GetMapping("/routers")
    @PreAuthorize("hasAnyRole('SYSADMIN','04')")
    @RequiresPermission(menu = "nav-finance_investor_routers", action = Action.VIEW)
    public ResponseEntity<List<InvestorRouterListItem>> getInvestorRouters(
            @RequestParam(required = false) UUID investorId) {

        UUID effectiveInvestorId = resolveInvestorId(investorId);
        if (effectiveInvestorId == null) {
            return ResponseEntity.notFound().build();
        }
        log.info("Investor routers requested for investor: {}", effectiveInvestorId);
        return ResponseEntity.ok(investorService.getInvestorRouters(effectiveInvestorId));
    }

    /** Read-only router page: figures, revenue and health of a router the investor holds. */
    @GetMapping("/routers/{deviceId}/overview")
    @PreAuthorize("hasAnyRole('SYSADMIN','04')")
    @RequiresPermission(menu = "nav-finance_investor_routers", action = Action.VIEW)
    public ResponseEntity<Map<String, Object>> getRouterOverview(@PathVariable Long deviceId) {
        return ResponseEntity.ok(routerViewService.overview(deviceId, viewerInvestorScope()));
    }

    /** Chart series of a router the investor holds. range: 1h, 24h, 7d or 30d. */
    @GetMapping("/routers/{deviceId}/series")
    @PreAuthorize("hasAnyRole('SYSADMIN','04')")
    @RequiresPermission(menu = "nav-finance_investor_routers", action = Action.VIEW)
    public ResponseEntity<Map<String, Object>> getRouterSeries(
            @PathVariable Long deviceId, @RequestParam(defaultValue = "24h") String range) {
        return ResponseEntity.ok(routerViewService.series(deviceId, viewerInvestorScope(), range));
    }

    /** Uptime and incidents of a router the investor holds. */
    @GetMapping("/routers/{deviceId}/reachability")
    @PreAuthorize("hasAnyRole('SYSADMIN','04')")
    @RequiresPermission(menu = "nav-finance_investor_routers", action = Action.VIEW)
    public ResponseEntity<Map<String, Object>> getRouterReachability(
            @PathVariable Long deviceId, @RequestParam(defaultValue = "7") int days) {
        return ResponseEntity.ok(routerViewService.reachability(deviceId, viewerInvestorScope(), days));
    }

    /** Revenue postings of a router the investor holds, newest first. */
    @GetMapping("/routers/{deviceId}/payments")
    @PreAuthorize("hasAnyRole('SYSADMIN','04')")
    @RequiresPermission(menu = "nav-finance_investor_routers", action = Action.VIEW)
    public ResponseEntity<List<Map<String, Object>>> getRouterPayments(
            @PathVariable Long deviceId, @RequestParam(defaultValue = "30") int days) {
        return ResponseEntity.ok(routerViewService.payments(deviceId, viewerInvestorScope(), days));
    }

    /** Null for a platform admin (any router); an investor is held to their own scope, never widened. */
    private UUID viewerInvestorScope() {
        if (SecurityUtils.isPlatformAdmin()) {
            return null;
        }
        UserPrincipal user = SecurityUtils.getCurrentUser();
        UUID scope = user != null ? user.getInvestorScope() : null;
        if (scope == null) {
            throw new ApiException("Investor scope is not linked to this account", HttpStatus.NOT_FOUND);
        }
        return scope;
    }
}
