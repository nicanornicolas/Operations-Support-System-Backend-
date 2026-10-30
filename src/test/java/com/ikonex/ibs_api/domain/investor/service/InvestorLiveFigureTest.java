package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.domain.investor.dto.InvestorRevenueSummaryResponse;
import com.ikonex.ibs_api.domain.investor.entity.AgreementStatus;
import com.ikonex.ibs_api.domain.investor.entity.CalculationBasis;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareRule;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType;
import com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository;
import com.ikonex.ibs_api.domain.investor.repository.InvestorBillingSnapshotRepository;
import com.ikonex.ibs_api.domain.investor.repository.RevenueShareRuleRepository;
import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.network.monitoring.repository.RouterHealthSnapshotRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The live monthly figure charges what the month-end statement will: each agreement's own rules. */
class InvestorLiveFigureTest {

    private final UUID investorAgreement = UUID.randomUUID();
    private final UUID companyAgreement = UUID.randomUUID();
    private final UUID bedak = UUID.randomUUID();
    private AccountPostingRepository postings;
    private InvestorAgreementRepository agreements;
    private RevenueShareRuleRepository rules;
    private InvestorService service;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        postings = mock(AccountPostingRepository.class);
        agreements = mock(InvestorAgreementRepository.class);
        rules = mock(RevenueShareRuleRepository.class);
        TenantRegistry registry = mock(TenantRegistry.class);
        when(registry.getId("CMP-BEDAK")).thenReturn(bedak);
        InvestorAgreement standing = InvestorAgreement.builder().id(companyAgreement).kind("COMPANY").status(AgreementStatus.ACTIVE).build();
        when(agreements.findByCompanyIdAndStatus(bedak, AgreementStatus.ACTIVE)).thenReturn(List.of(standing));
        // the investor's agreement: 5% of hotspot, KES 40 per paying PPPoE customer
        rule(investorAgreement, RevenueShareServiceType.HOTSPOT, CalculationBasis.PERCENTAGE_OF_GROSS, "5");
        rule(investorAgreement, RevenueShareServiceType.PPPOE, CalculationBasis.FIXED_PER_ACTIVE_SUBSCRIBER, "40");
        // the company's own: 3% and KES 25
        rule(companyAgreement, RevenueShareServiceType.HOTSPOT, CalculationBasis.PERCENTAGE_OF_GROSS, "3");
        rule(companyAgreement, RevenueShareServiceType.PPPOE, CalculationBasis.FIXED_PER_ACTIVE_SUBSCRIBER, "25");
        jdbc = mock(JdbcTemplate.class);
        com.ikonex.ibs_api.platform.tenancy.CompanyWork work = mock(com.ikonex.ibs_api.platform.tenancy.CompanyWork.class);
        // in a unit test there is no database binding to change: run the work in place
        when(work.callUnder(any(), org.mockito.ArgumentMatchers.anyString(), any())).thenAnswer(invocation ->
                ((java.util.function.Supplier<?>) invocation.getArgument(2)).get());
        service = new InvestorService(postings, agreements, mock(InvestorBillingSnapshotRepository.class),
                mock(RouterHealthSnapshotRepository.class), jdbc, new InvestorChargeEngine(), rules, registry, work);
    }

    @Test
    void eachAgreementIsChargedByItsOwnRules() {
        when(postings.findRevenuePostingsScoped(eq("CMP-BEDAK"), isNull(), any(), any())).thenReturn(List.of(
                posting("HOTSPOT", "1000", investorAgreement, null),
                posting("PPPOE", "1500", investorAgreement, 11L),
                posting("HOTSPOT", "2000", null, null),
                posting("HOTSPOT", "500", null, null),
                posting("PPPOE", "1500", null, 12L)));

        InvestorRevenueSummaryResponse summary = service.getRevenueSummary("CMP-BEDAK", null, YearMonth.of(2026, 10));

        // hotspot: 5% of 1000 + 3% of 2500 = 50 + 75
        assertEquals(0, new BigDecimal("125").compareTo(summary.hotspotMaintenanceFee()));
        // PPPoE: one investor customer at 40 + one company customer at 25
        assertEquals(0, new BigDecimal("65").compareTo(summary.pppoeMaintenanceFee()));
        assertEquals(0, new BigDecimal("190").compareTo(summary.totalMaintenanceDue()));
        // the standing agreement is looked up once, not per line
        verify(agreements, times(1)).findByCompanyIdAndStatus(bedak, AgreementStatus.ACTIVE);
        // gross revenue is the revenue side of each payment, counted once
        assertEquals(0, new BigDecimal("3500").compareTo(summary.hotspotGrossRevenue()));
        assertEquals(0, new BigDecimal("6500").compareTo(summary.totalGrossRevenue()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void anInvestorSeesWhatTheirRoutersTookInOverTheWholeMonth() {
        UUID investor = UUID.randomUUID();
        when(postings.findRevenuePostingsScoped(isNull(), eq(investor), any(), any())).thenReturn(List.of(
                posting("HOTSPOT", "2370", investorAgreement, null)));
        when(postings.findRevenueByRouterScoped(isNull(), eq(investor), any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{96L, "BEDAK-NEWYORK", "BEDAK-NEWYORK", new BigDecimal("2370"), 0, new BigDecimal("2370")}));
        // the whole month on each router the investor held, read on their behalf
        when(jdbc.query(org.mockito.ArgumentMatchers.anyString(), any(org.springframework.jdbc.core.RowMapper.class),
                any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of(
                new InvestorService.RouterMonth(96L, "BEDAK-NEWYORK", "BEDAK-NEWYORK", new BigDecimal("94645")),
                new InvestorService.RouterMonth(97L, "BEDAK-UJAMAA 1", "UJAMAA", new BigDecimal("12000"))));

        InvestorRevenueSummaryResponse summary = service.getRevenueSummary(null, investor, YearMonth.of(2026, 10));

        assertEquals(0, new BigDecimal("106645").compareTo(summary.routersMonthRevenue()));
        assertEquals(0, new BigDecimal("2370").compareTo(summary.totalGrossRevenue()));
        assertEquals(2, summary.routerBreakdown().size());
        assertEquals(0, new BigDecimal("94645").compareTo(summary.routerBreakdown().get(0).routerMonthRevenue()));
        // held in the month, nothing credited yet: still listed
        assertEquals("BEDAK-UJAMAA 1", summary.routerBreakdown().get(1).routerName());
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.routerBreakdown().get(1).totalAttributedRevenue()));
    }

    @Test
    void aCompanyViewHasNoRouterMonthFigure() {
        when(postings.findRevenuePostingsScoped(eq("CMP-BEDAK"), isNull(), any(), any())).thenReturn(List.of());
        assertEquals(null, service.getRevenueSummary("CMP-BEDAK", null, YearMonth.of(2026, 10)).routersMonthRevenue());
    }

    private void rule(UUID agreement, RevenueShareServiceType type, CalculationBasis basis, String rate) {
        when(rules.findByAgreementIdAndServiceTypeAndIsActiveTrue(agreement, type)).thenReturn(List.of(
                RevenueShareRule.builder().agreementId(agreement).serviceType(type).calculationBasis(basis)
                        .rateValue(new BigDecimal(rate)).isActive(true).build()));
    }

    /** The revenue side of a payment of {@code amount}: a credit, so stored negative. */
    private static AccountPosting posting(String service, String amount, UUID agreement, Long customer) {
        return AccountPosting.builder().serviceType(service).amount(new BigDecimal(amount).negate())
                .investorAgreementId(agreement).customerId(customer).companyId("CMP-BEDAK").build();
    }
}
