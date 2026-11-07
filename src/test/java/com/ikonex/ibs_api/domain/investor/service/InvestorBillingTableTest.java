package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.domain.investor.dto.InvestorAdminDtos.Fees;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeCollectionService.ReceivingAccount;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.AgreementBalance;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The investor list's fee columns, and what a paybill invoice tells the investor to enter. */
class InvestorBillingTableTest {

    private static final UUID INVESTOR = UUID.randomUUID();

    private static AgreementBalance balance(String code, String company, String charged, String paid, String status,
                                            LocalDate due, LocalDate suspend) {
        BigDecimal c = new BigDecimal(charged), p = new BigDecimal(paid);
        return new AgreementBalance(UUID.randomUUID(), code, code + " routers", UUID.randomUUID(), "CMP-" + company,
                company, INVESTOR, "INV-000018", "Adrinold01", c, p, c.subtract(p), due, suspend, status, "INVESTOR");
    }

    @Test
    void theListAddsUpAnInvestorsAgreementsAndShowsTheWorstStanding() {
        Fees fees = InvestorRegistryService.summarize(List.of(
                balance("AGR-1", "Adrinold", "500", "500", "GOOD", null, null),
                balance("AGR-2", "Bedak", "300", "100", "OVERDUE", LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 15)),
                balance("AGR-3", "Kona", "50", "0", "DUE", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 15))));
        assertEquals(0, new BigDecimal("850").compareTo(fees.charged()));
        assertEquals(0, new BigDecimal("600").compareTo(fees.paid()));
        assertEquals(0, new BigDecimal("250").compareTo(fees.outstanding()));
        assertEquals("OVERDUE", fees.standing());
        assertEquals(LocalDate.of(2026, 11, 10), fees.nextDueDate());
        // only the agreements still owing are offered for a prompt or an invoice
        assertEquals(List.of("AGR-2", "AGR-3"), fees.owing().stream().map(o -> o.agreementCode()).toList());
    }

    @Test
    void aPaybillInvoiceSaysWhatToEnterForEachAgreement() {
        ReceivingAccount paybill = new ReceivingAccount("PAYBILL", "4326865", null, true);
        List<AgreementBalance> owing = List.of(
                balance("AGR-2", "Bedak", "300", "100", "OVERDUE", LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 15)));
        String body = InvestorInvoiceService.body("Adrinold01", owing, paybill);
        assertTrue(body.contains("system fee you owe the platform: KSh 200.00"));
        assertTrue(body.contains("AGR-2 AGR-2 routers (Bedak): KSh 200.00, due 10 Nov 2026"));
        assertTrue(body.contains("KSh 200.00: M-Pesa paybill 4326865, account AGR-2"));
        assertTrue(body.contains("Pay the system fee"));
        assertEquals("System fee owed KSh 200.00. AGR-2: KSh 200.00 due 10 Nov, M-Pesa paybill 4326865, account AGR-2",
                InvestorInvoiceService.text(owing, paybill));
    }

    @Test
    void aTillOrBankIsDescribedAsSuch() {
        assertEquals("M-Pesa till 512345, then send the M-Pesa code quoting AGR-2",
                InvestorInvoiceService.instructions(new ReceivingAccount("TILL", "174379", "512345", true), "AGR-2"));
        assertEquals("bank transfer to account 0123456789 (KCB Moi Avenue), quoting AGR-2",
                InvestorInvoiceService.instructions(new ReceivingAccount("BANK", "0123456789", "KCB Moi Avenue", false), "AGR-2"));
    }

    @Test
    void aMonthAddsUpItsAgreementsAndKeepsTheWorstStanding() {
        var month = java.time.YearMonth.parse("2026-10");
        var settled = new com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.MonthShare(UUID.randomUUID(),
                new BigDecimal("200"), new BigDecimal("200"), BigDecimal.ZERO,
                LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-15"), "GOOD");
        var late = new com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.MonthShare(UUID.randomUUID(),
                new BigDecimal("300"), new BigDecimal("50"), new BigDecimal("250"),
                LocalDate.parse("2026-11-08"), LocalDate.parse("2026-11-13"), "OVERDUE");
        var fees = InvestorRegistryService.summarizeMonth(month, true, new BigDecimal("16000"), 4, List.of(settled, late));

        assertEquals("2026-10", fees.month());
        assertTrue(fees.statement());
        assertEquals(0, new BigDecimal("500").compareTo(fees.charged()));
        assertEquals(0, new BigDecimal("250").compareTo(fees.paid()));
        assertEquals(0, new BigDecimal("250").compareTo(fees.outstanding()));
        assertEquals("OVERDUE", fees.standing());
        assertEquals(LocalDate.parse("2026-11-08"), fees.dueDate());
        assertEquals(4, fees.pppoeCustomers());
    }
}
