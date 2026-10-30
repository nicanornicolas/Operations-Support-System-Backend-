package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AgreementRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AssignRouterRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.InvestorRequest;
import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.RuleRequest;
import com.ikonex.ibs_api.domain.investor.entity.AgreementStatus;
import com.ikonex.ibs_api.domain.investor.entity.CalculationBasis;
import com.ikonex.ibs_api.domain.investor.entity.Investor;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType;
import com.ikonex.ibs_api.domain.investor.entity.RouterOwnershipHistory;
import com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository;
import com.ikonex.ibs_api.domain.investor.repository.InvestorRepository;
import com.ikonex.ibs_api.domain.investor.repository.RevenueShareRuleRepository;
import com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Who may set an investor up, and the rules of router ownership. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InvestorRegistryServiceTest {

    private static final UUID BEDAK = UUID.randomUUID();
    private static final UUID ADRINOLD = UUID.randomUUID();

    @Mock InvestorRepository investors;
    @Mock InvestorAgreementRepository agreements;
    @Mock RevenueShareRuleRepository rules;
    @Mock RouterOwnershipHistoryRepository ownership;
    @Mock JdbcTemplate jdbc;
    @Mock CompanyAssignment companyAssignment;
    @Mock CompanyAccess companyAccess;
    @Mock TenantRegistry tenantRegistry;
    @Mock AuditLogService audit;
    @Mock com.ikonex.ibs_api.platform.tenancy.CompanyWork companyWork;

    InvestorRegistryService service;
    UUID investorId = UUID.randomUUID();
    InvestorAgreement bedakAgreement;

    @BeforeEach
    void setUp() {
        service = new InvestorRegistryService(investors, agreements, rules, ownership, jdbc, companyAssignment,
                companyAccess, tenantRegistry, audit, companyWork);
        // in a unit test there is no database binding to change: run the work in place
        when(companyWork.callUnder(any(), anyString(), any())).thenAnswer(invocation ->
                ((java.util.function.Supplier<?>) invocation.getArgument(2)).get());
        bedakAgreement = InvestorAgreement.builder().id(UUID.randomUUID()).agreementCode("AGR-000001")
                .companyId(BEDAK).investorId(investorId).name("Westlands routers")
                .effectiveStartDate(LocalDate.of(2026, 10, 1)).status(AgreementStatus.ACTIVE).build();
        when(agreements.findById(bedakAgreement.getId())).thenReturn(Optional.of(bedakAgreement));
        when(investors.findById(investorId)).thenReturn(Optional.of(
                Investor.builder().id(investorId).code("INV-000001").legalName("Jane Capital").build()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void signIn(String role, String company) {
        UserPrincipal user = UserPrincipal.builder().username("u").role(role).companyId(company).companyScope(company).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @SuppressWarnings("unchecked")
    private void routerBelongsTo(long routerId, UUID tenant) {
        when(jdbc.query(eq("SELECT tenant_id FROM network_device WHERE id = ?"), any(ResultSetExtractor.class), eq(routerId)))
                .thenReturn(tenant);
    }

    @Test
    void aCompanyAdminCannotRegisterAnInvestor() {
        signIn("01", "CMP-BDK-001");
        ApiException e = assertThrows(ApiException.class,
                () -> service.createInvestor(new InvestorRequest("Jane Capital", null, null, null, null, null)));
        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
        verify(investors, never()).saveAndFlush(any());
    }

    @Test
    void aCompanyAdminCannotWriteAnAgreement() {
        signIn("01", "CMP-BDK-001");
        ApiException e = assertThrows(ApiException.class, () -> service.createAgreement(investorId,
                new AgreementRequest(null, "Westlands", LocalDate.of(2026, 10, 1), null, List.of(), null)));
        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
    }

    @Test
    void twoInvestorsCannotShareOneName() {
        signIn("SYSADMIN", null);
        when(investors.existsByKindAndLegalNameIgnoreCase("INVESTOR", "Jane Capital")).thenReturn(true);
        ApiException e = assertThrows(ApiException.class,
                () -> service.createInvestor(new InvestorRequest(" Jane Capital ", null, null, null, null, null)));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
    }

    @Test
    void aCompanysOwnRecordDoesNotTakeTheNameFromAnInvestor() {
        signIn("SYSADMIN", null);
        when(investors.saveAndFlush(any())).thenAnswer(invocation -> {
            Investor saved = invocation.getArgument(0);
            saved.setId(investorId);
            return saved;
        });

        service.createInvestor(new InvestorRequest("Beesmart F", null, null, null, null, null));

        // only investors are compared: company Beesmart F's own record is not
        verify(investors).existsByKindAndLegalNameIgnoreCase("INVESTOR", "Beesmart F");
        verify(investors).saveAndFlush(any());
    }

    private void history(String table, int count) {
        when(jdbc.queryForObject(eq("SELECT count(*) FROM " + table + " WHERE investor_id = ?"), eq(Integer.class),
                eq(investorId))).thenReturn(count);
    }

    @Test
    void anInvestorWithHistoryIsRetiredNotDeleted() {
        signIn("SYSADMIN", null);
        history("investor_agreements", 1);
        history("router_ownership_history", 2);
        ApiException e = assertThrows(ApiException.class, () -> service.deleteInvestor(investorId));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals("Investor INV-000001 has history (1 agreement(s), 2 router assignment(s)) and cannot be deleted. "
                + "Retire it instead.", e.getMessage());
        verify(investors, never()).delete(any());
    }

    @Test
    void anInvestorWithALoginInUseIsNotDeleted() {
        signIn("SYSADMIN", null);
        when(jdbc.queryForObject(eq("SELECT count(*) FROM users WHERE investor_id = ? AND deleted_at IS NULL"),
                eq(Integer.class), eq(investorId))).thenReturn(1);
        ApiException e = assertThrows(ApiException.class, () -> service.deleteInvestor(investorId));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        verify(investors, never()).delete(any());
    }

    @Test
    void anInvestorWithNoHistoryIsDeletedWithItsCompanyLinks() {
        signIn("SYSADMIN", null);
        service.deleteInvestor(investorId);
        verify(jdbc).update("DELETE FROM company_investors WHERE investor_id = ?", investorId);
        verify(investors).delete(any());
    }

    @Test
    void onlyASysadminDeletesAnInvestor() {
        signIn("01", "CMP-BDK-001");
        ApiException e = assertThrows(ApiException.class, () -> service.deleteInvestor(investorId));
        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
        verify(investors, never()).delete(any());
    }

    @Test
    void aCompanysOwnRecordIsNeverDeleted() {
        signIn("SYSADMIN", null);
        when(investors.findById(investorId)).thenReturn(Optional.of(Investor.builder().id(investorId)
                .code("INV-000005").legalName("Beesmart F").kind("COMPANY").build()));
        ApiException e = assertThrows(ApiException.class, () -> service.deleteInvestor(investorId));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        verify(investors, never()).delete(any());
    }

    @Test
    void aRuleIsWrittenPerServiceAndAPercentageStaysWithinOneHundred() {
        signIn("SYSADMIN", null);
        when(companyAssignment.resolveForNewRecord(null)).thenReturn("CMP-BDK-001");
        when(tenantRegistry.getId("CMP-BDK-001")).thenReturn(BEDAK);
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(1L);
        when(agreements.saveAndFlush(any())).thenReturn(bedakAgreement);

        ApiException all = assertThrows(ApiException.class, () -> service.createAgreement(investorId,
                new AgreementRequest(null, "x", LocalDate.of(2026, 10, 1), null, List.of(new RuleRequest(
                        RevenueShareServiceType.ALL, CalculationBasis.FIXED_MONTHLY, BigDecimal.ONE)), null)));
        assertEquals(HttpStatus.BAD_REQUEST, all.getStatus());

        ApiException pct = assertThrows(ApiException.class, () -> service.createAgreement(investorId,
                new AgreementRequest(null, "x", LocalDate.of(2026, 10, 1), null, List.of(new RuleRequest(
                        RevenueShareServiceType.HOTSPOT, CalculationBasis.PERCENTAGE_OF_GROSS, new BigDecimal("101"))), null)));
        assertEquals(HttpStatus.BAD_REQUEST, pct.getStatus());
    }

    private static final List<RuleRequest> HOTSPOT_RULE = List.of(new RuleRequest(
            RevenueShareServiceType.HOTSPOT, CalculationBasis.PERCENTAGE_OF_GROSS, new BigDecimal("3")));

    private void creatingAnAgreementWithBedak() {
        signIn("SYSADMIN", null);
        when(companyAssignment.resolveForNewRecord(null)).thenReturn("CMP-BDK-001");
        when(tenantRegistry.getId("CMP-BDK-001")).thenReturn(BEDAK);
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(1L);
        when(agreements.saveAndFlush(any())).thenReturn(bedakAgreement);
    }

    @Test
    void theRoutersChosenWithAnAgreementAreOwnedFromItsFirstDay() {
        creatingAnAgreementWithBedak();
        routerBelongsTo(38L, BEDAK);
        routerBelongsTo(41L, BEDAK);
        when(ownership.saveAndFlush(any())).thenAnswer(invocation -> {
            RouterOwnershipHistory saved = invocation.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        });

        service.createAgreement(investorId, new AgreementRequest(null, "Westlands routers", LocalDate.of(2026, 10, 1),
                null, HOTSPOT_RULE, List.of(38L, 41L, 38L)));

        org.mockito.ArgumentCaptor<RouterOwnershipHistory> owned = org.mockito.ArgumentCaptor.forClass(RouterOwnershipHistory.class);
        verify(ownership, org.mockito.Mockito.times(2)).saveAndFlush(owned.capture());
        assertEquals(List.of(38L, 41L), owned.getAllValues().stream().map(RouterOwnershipHistory::getRouterId).toList());
        owned.getAllValues().forEach(o -> {
            assertEquals(LocalDateTime.of(2026, 10, 1, 0, 0), o.getStartDate());
            assertEquals(bedakAgreement.getId(), o.getAgreementId());
            assertEquals(investorId, o.getInvestorId());
        });
    }

    @Test
    void anAgreementIsRefusedWhenOneOfItsRoutersAlreadyHasAnOwner() {
        creatingAnAgreementWithBedak();
        routerBelongsTo(38L, BEDAK);
        when(ownership.findByRouterIdAndEndDateIsNull(38L)).thenReturn(Optional.of(RouterOwnershipHistory.builder()
                .routerId(38L).investorId(UUID.randomUUID()).startDate(LocalDateTime.of(2026, 9, 2, 0, 0)).build()));
        when(jdbc.query(eq("SELECT name FROM network_device WHERE id = ?"), any(ResultSetExtractor.class), eq(38L)))
                .thenReturn("ADRINOLD-WESTLANDS");

        ApiException e = assertThrows(ApiException.class, () -> service.createAgreement(investorId,
                new AgreementRequest(null, "Westlands routers", LocalDate.of(2026, 10, 1), null, HOTSPOT_RULE, List.of(38L))));

        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals("Router ADRINOLD-WESTLANDS already has an owner since 2026-09-02. End that assignment first.",
                e.getMessage());
        verify(ownership, never()).saveAndFlush(any());
    }

    @Test
    void anAgreementOfAnotherCompanyIsNotFound() {
        signIn("01", "CMP-ADR-001");
        doThrow(new ApiException("Agreement not found", HttpStatus.NOT_FOUND))
                .when(companyAccess).requireTenantOrNotFound(eq(BEDAK), anyString());
        ApiException e = assertThrows(ApiException.class, () -> service.assignRouter(
                new AssignRouterRequest(54L, bedakAgreement.getId(), null, null)));
        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
        verify(ownership, never()).saveAndFlush(any());
    }

    @Test
    void aRouterOfAnotherCompanyCannotBeAssignedUnderThisAgreement() {
        signIn("01", "CMP-BDK-001");
        routerBelongsTo(54L, ADRINOLD);
        ApiException e = assertThrows(ApiException.class, () -> service.assignRouter(
                new AssignRouterRequest(54L, bedakAgreement.getId(), null, null)));
        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
        verify(ownership, never()).saveAndFlush(any());
    }

    @Test
    void aRouterThatAlreadyHasAnOwnerIsRefused() {
        signIn("01", "CMP-BDK-001");
        routerBelongsTo(38L, BEDAK);
        when(ownership.findByRouterIdAndEndDateIsNull(38L)).thenReturn(Optional.of(RouterOwnershipHistory.builder()
                .routerId(38L).investorId(UUID.randomUUID()).startDate(LocalDateTime.of(2026, 10, 2, 0, 0)).build()));
        ApiException e = assertThrows(ApiException.class, () -> service.assignRouter(
                new AssignRouterRequest(38L, bedakAgreement.getId(), LocalDateTime.of(2026, 10, 5, 0, 0), null)));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        verify(ownership, never()).saveAndFlush(any());
    }

    @Test
    void theDatabaseRuleOnOverlappingPeriodsIsReportedAsAConflict() {
        signIn("SYSADMIN", null);
        routerBelongsTo(38L, BEDAK);
        when(ownership.findByRouterIdAndEndDateIsNull(38L)).thenReturn(Optional.empty());
        when(ownership.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("router_single_owner"));
        ApiException e = assertThrows(ApiException.class, () -> service.assignRouter(
                new AssignRouterRequest(38L, bedakAgreement.getId(), LocalDateTime.of(2026, 10, 5, 0, 0), null)));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
    }

    @Test
    void ownershipCannotStartBeforeTheAgreement() {
        signIn("SYSADMIN", null);
        routerBelongsTo(38L, BEDAK);
        ApiException e = assertThrows(ApiException.class, () -> service.assignRouter(
                new AssignRouterRequest(38L, bedakAgreement.getId(), LocalDateTime.of(2026, 9, 1, 0, 0), null)));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
    }

    @Test
    void anEndedAgreementTakesNoNewRouter() {
        signIn("SYSADMIN", null);
        bedakAgreement.setStatus(AgreementStatus.TERMINATED);
        ApiException e = assertThrows(ApiException.class, () -> service.assignRouter(
                new AssignRouterRequest(38L, bedakAgreement.getId(), null, null)));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
    }

    private static final String CREDIT = """
                UPDATE account_postings SET investor_id = ?, investor_agreement_id = ?
                 WHERE router_id = ? AND company_id = ? AND investor_id IS NULL AND occurred_at >= ?
                """;

    @SuppressWarnings("unchecked")
    private void lastStatementMonth(String period) {
        when(jdbc.query(eq("SELECT max(period_year_month) FROM investor_billing_snapshots WHERE company_id = ?"),
                any(ResultSetExtractor.class), eq(BEDAK))).thenReturn(period);
    }

    private void assigningRouter38() {
        signIn("SYSADMIN", null);
        routerBelongsTo(38L, BEDAK);
        when(tenantRegistry.getCode(BEDAK)).thenReturn("CMP-BDK-001");
        when(ownership.saveAndFlush(any())).thenAnswer(invocation -> {
            RouterOwnershipHistory saved = invocation.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        });
    }

    @Test
    void anOwnershipDatedEarlierTakesTheRevenueAlreadyPostedSinceThen() {
        assigningRouter38();
        lastStatementMonth("2026-09");
        LocalDateTime midnight = LocalDateTime.of(2026, 10, 30, 0, 0);
        try {
            service.assignRouter(new AssignRouterRequest(38L, bedakAgreement.getId(), midnight, null));
        } catch (java.util.NoSuchElementException ignored) {
            // the view read back afterwards is not mocked
        }
        verify(jdbc).update(CREDIT, investorId, bedakAgreement.getId(), 38L, "CMP-BDK-001",
                java.sql.Timestamp.valueOf(midnight));
    }

    @Test
    void revenueOfAMonthAlreadyBilledStaysWhereItWas() {
        assigningRouter38();
        lastStatementMonth("2026-10");
        try {
            service.assignRouter(new AssignRouterRequest(38L, bedakAgreement.getId(), LocalDateTime.of(2026, 10, 5, 0, 0), null));
        } catch (java.util.NoSuchElementException ignored) {
            // the view read back afterwards is not mocked
        }
        // October has a statement: only revenue from November on is taken
        verify(jdbc).update(CREDIT, investorId, bedakAgreement.getId(), 38L, "CMP-BDK-001",
                java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 11, 1, 0, 0)));
    }

    @Test
    void anOwnershipEndedEarlierGivesTheLaterRevenueBack() {
        signIn("SYSADMIN", null);
        when(tenantRegistry.getCode(BEDAK)).thenReturn("CMP-BDK-001");
        UUID assignment = UUID.randomUUID();
        when(ownership.findById(assignment)).thenReturn(Optional.of(RouterOwnershipHistory.builder().id(assignment)
                .routerId(38L).investorId(investorId).agreementId(bedakAgreement.getId())
                .startDate(LocalDateTime.of(2026, 10, 1, 0, 0)).build()));
        LocalDateTime end = LocalDateTime.of(2026, 10, 20, 0, 0);
        try {
            service.endAssignment(assignment, end);
        } catch (java.util.NoSuchElementException ignored) {
            // the view read back afterwards is not mocked
        }
        verify(jdbc).update("""
                UPDATE account_postings SET investor_id = NULL, investor_agreement_id = NULL
                 WHERE router_id = ? AND company_id = ? AND investor_agreement_id = ? AND occurred_at >= ?
                """, 38L, "CMP-BDK-001", bedakAgreement.getId(), java.sql.Timestamp.valueOf(end));
    }

    @Test
    void anAgreementWithRoutersStillAssignedCannotBeEnded() {
        signIn("SYSADMIN", null);
        when(ownership.findByAgreementIdAndEndDateIsNull(bedakAgreement.getId()))
                .thenReturn(List.of(RouterOwnershipHistory.builder().routerId(38L).build()));
        ApiException e = assertThrows(ApiException.class, () -> service.updateAgreement(bedakAgreement.getId(),
                new com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.AgreementUpdateRequest(null, null, "TERMINATED")));
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
    }
}
