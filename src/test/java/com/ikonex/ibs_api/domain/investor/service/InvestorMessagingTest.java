package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;
import com.ikonex.ibs_api.domain.investor.service.InvestorMessageService.Message;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a message to investors must carry, and what the "statement ready" email says. */
class InvestorMessagingTest {

    @Test
    void aMessageGoesByEmailTextOrBoth() {
        assertThrows(ApiException.class, () -> InvestorMessageService.checked(new Message("S", "Body", null, false, false)));
        assertThrows(ApiException.class, () -> InvestorMessageService.checked(new Message("S", "  ", null, true, false)));
        // an email needs a subject; a text does not
        assertThrows(ApiException.class, () -> InvestorMessageService.checked(new Message(" ", "Body", null, true, false)));
        Message text = InvestorMessageService.checked(new Message(null, "Body", null, false, true));
        assertEquals("Body", text.smsText());
    }

    @Test
    void aTextIsTheStartOfTheMessageWhenNoneIsWritten() {
        String long_ = "word ".repeat(200);
        Message m = InvestorMessageService.checked(new Message("S", long_, null, true, true));
        assertEquals(InvestorMessageService.MAX_SMS, m.smsText().length());
        assertTrue(m.smsText().endsWith("..."));
        // one written by hand is never cut: it is refused when too long
        assertThrows(ApiException.class, () -> InvestorMessageService.checked(new Message("S", "Body", long_, true, true)));
    }

    @Test
    void theStatementEmailGivesTheFiguresAndTheDueDays() {
        InvestorBillingSnapshot s = InvestorBillingSnapshot.builder().snapshotNumber("STMT-1").periodYearMonth("2026-10")
                .hotspotGrossRevenue(new BigDecimal("2445")).activePppoeSubscribers(2)
                .totalMaintenanceDue(new BigDecimal("123.35")).build();
        InvestorAgreement a = InvestorAgreement.builder().name("Bedak New York").agreementCode("AGR-000012").build();
        String body = InvestorStatementNotice.body(s, a, "October 2026", "Bedak",
                new LocalDate[]{LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 15)});
        assertTrue(body.contains("STMT-1 for October 2026"));
        assertTrue(body.contains("KSh 2,445.00"));
        assertTrue(body.contains("System fee: KSh 123.35"));
        assertTrue(body.contains("due by 10 November 2026; service on these routers is suspended from 15 November 2026"));
        assertTrue(InvestorStatementNotice.body(s, a, "October 2026", "Bedak", null).contains("Nothing is due"));
    }

    @Test
    void thePdfDrawsOnlyWhatHelveticaCan() {
        assertEquals("Café ? ok", InvestorStatementPdfService.safe("Café → ok"));
        assertEquals("a b", InvestorStatementPdfService.safe("a\nb"));
        assertEquals("KSh 1,234.50", InvestorStatementPdfService.kes(new BigDecimal("1234.5")));
    }
}
