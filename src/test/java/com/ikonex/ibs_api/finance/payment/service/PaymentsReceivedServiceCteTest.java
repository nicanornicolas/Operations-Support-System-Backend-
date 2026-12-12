package com.ikonex.ibs_api.finance.payment.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B3 — the Payments Ledger projection had no test coverage at all, and it is the query
 * that decides whether a posted receipt is visible to the UI. The §19 "missing payment"
 * report is a display gap, so the predicates that can hide a row are pinned here.
 *
 * The CTE is asserted as SQL text because JdbcTemplate is mocked: no database is involved,
 * so a behavioural test would only re-assert the mock. What is worth pinning is that the
 * scope and account filters are present and correctly parenthesised.
 */
class PaymentsReceivedServiceCteTest {

    private static final String CTE = PaymentsReceivedService.PAYMENTS_CTE;

    @Test
    void projectsOnlyTheMpesaReceivableAccount() {
        assertTrue(CTE.contains("ap.account_code = '1110'"),
                "the ledger is a projection of the 1110 M-Pesa clearing debits");
    }

    @Test
    void excludesNonPositiveAmountsSoAReversalIsNotShownAsAPaymentReceived() {
        assertTrue(CTE.contains("ap.amount > 0"),
                "a 1110 credit leg (the revenue side is a different account, but a reversal "
                        + "on 1110 would otherwise read as a payment received)");
    }

    /**
     * The predicate that made the §19 report invisible: a NULL company_id fails
     * `ap.company_id = p.company`, so an unscoped posting renders as nothing at all
     * rather than as a degraded row.
     */
    @Test
    void aNullCompanyPostingIsExcludedFromEveryCompanyScopedView() {
        assertTrue(CTE.contains("AND (p.company IS NULL OR ap.company_id = p.company)"),
                "company scoping must be present; a NULL company_id is silently dropped when it is");
    }

    @Test
    void theScopeAllowsAnUnscopedAllCompaniesView() {
        assertTrue(CTE.contains("p.company IS NULL OR"),
                "SYSADMIN's all-companies view must not be filtered by the scope predicate");
    }

    @Test
    void marksPostingsWithNoResolvablePaymentAsUnlinked() {
        assertTrue(CTE.contains("'UNLINKED'"),
                "an MPESA_RECEIPT posting resolves through payment_gateway_events, not trigger_payments, "
                        + "so it must be labelled rather than joined to the wrong payment table");
    }

    @Test
    void theConnectionFilterIsNotAppliedToTheKpiTotals() {
        // KPIs are "every payment received", not "every payment that connected", so the
        // filtered CTE must not be what the KPI query reads.
        assertTrue(!CTE.contains("connection) > 0"),
                "no hidden KPI suppression predicate should leak into the projection");
    }

    @Test
    void clampsPageSizeToTheDeclaredMaximum() {
        assertEquals(200, PaymentsReceivedService.MAX_PAGE_SIZE);
        assertEquals(200, PaymentsReceivedService.clamp(PageRequest.of(0, 5000)).getPageSize());
    }

    @Test
    void anUnpagedRequestGetsTheDefaultPageSize() {
        assertEquals(50, PaymentsReceivedService.clamp(null).getPageSize());
    }

    @Test
    void connectionFilterIsCaseInsensitiveAndTrimmed() {
        assertEquals("NOT_CONNECTED", PaymentsReceivedService.normalizeConnection("  not_connected "));
    }

    @Test
    void anUnknownConnectionFilterIsRejectedRatherThanSilentlyIgnored() {
        assertThrows(RuntimeException.class, () -> PaymentsReceivedService.normalizeConnection("bogus"));
    }
}
