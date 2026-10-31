package com.ikonex.ibs_api.domain.investor.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** How one agreement's fee is shared among its routers, and which standing an investor shows. */
class InvestorPortfolioServiceTest {

    @Test
    void aRouterCarriesTheShareOfTheFeeItsRevenueEarned() {
        // agreement fee 30 on a base of 1000: a router with 250 of it carries 7.50
        assertEquals(new BigDecimal("7.50"), InvestorPortfolioService.share(new BigDecimal("30"),
                new BigDecimal("250"), new BigDecimal("1000")));
        // two of four paying PPPoE customers: half the PPPoE fee
        assertEquals(new BigDecimal("50.00"), InvestorPortfolioService.share(new BigDecimal("100"),
                new BigDecimal("2"), new BigDecimal("4")));
    }

    @Test
    void nothingIsSharedWhenThereIsNoBase() {
        assertEquals(BigDecimal.ZERO, InvestorPortfolioService.share(new BigDecimal("30"), BigDecimal.ZERO, BigDecimal.ZERO));
        assertEquals(BigDecimal.ZERO, InvestorPortfolioService.share(new BigDecimal("30"), new BigDecimal("5"), BigDecimal.ZERO));
    }

    @Test
    void theInvestorShowsTheWorstStandingOfItsAgreements() {
        assertEquals("OVERDUE", InvestorPortfolioService.worst(List.of("GOOD", "OVERDUE", "DUE")));
        assertEquals("SUSPENDED", InvestorPortfolioService.worst(List.of("SUSPENDED", "GOOD")));
        assertEquals("GOOD", InvestorPortfolioService.worst(List.of()));
    }
}
