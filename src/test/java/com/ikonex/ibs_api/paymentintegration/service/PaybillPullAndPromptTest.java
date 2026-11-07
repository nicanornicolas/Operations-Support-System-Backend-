package com.ikonex.ibs_api.paymentintegration.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.domain.company.service.PaymentShortCodeDirectory;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Safaricom's production Pull answer of 7 Nov 2026 (Adrinold, 4327155) and prompt payments seen by C2B. */
class PaybillPullAndPromptTest {

    private static final String ADRINOLD_PAGE = """
            {"ResponseRefID":"7e5d","ResponseCode":"1000","ResponseMessage":"Success",
             "Response":[[{"transactionId":"UK77N183QY","trxDate":"2026-11-07T08:43:00+03:00","msisdn":"254757096550",
               "sender":"MPESA","transactiontype":"c2b-paybill-debi","billreference":"IBS_HOTSPOT_5","amount":"15.00",
               "organizationname":"ADRINOLD NETWORKS"}]],
             "CurrentPage":0,"PageSize":100,"TotalPages":1,"HasNext":false,"HasPrevious":false,"TotalRecords":38}
            """;

    private DarajaReconciliationService service() {
        return new DarajaReconciliationService(null, null, null, new ObjectMapper(),
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void readsTheProductionAnswer() throws Exception {
        var lines = service().parseTransactions("CMP-ADR-001", ADRINOLD_PAGE);
        assertEquals(1, lines.size());
        assertEquals("UK77N183QY", lines.get(0).receiptNo());
        assertEquals(new BigDecimal("15.00"), lines.get(0).amount());
        assertEquals("IBS_HOTSPOT_5", lines.get(0).billReference());
        assertEquals(LocalDateTime.of(2026, 11, 7, 8, 43, 0), lines.get(0).transactionDate());
    }

    @Test
    void pagesByPageNumber() {
        var service = service();
        assertTrue(service.nextPage(ADRINOLD_PAGE, 38).last());
        var more = service.nextPage("{\"CurrentPage\":0,\"PageSize\":100,\"HasNext\":true}", 100);
        assertFalse(more.last());
        assertEquals("1", more.offset());
        assertEquals("3", service.nextPage("{\"CurrentPage\":2,\"HasNext\":true}", 300).offset());
        // an answer without page numbers: by line count, as before
        assertEquals("100", service.nextPage("{\"Transactions\":[]}", 100).offset());
    }

    @Test
    void knowsThePromptReferences() {
        assertTrue(PaybillTransactionRegister.isPromptReference("IBS_HOTSPOT_5"));
        assertTrue(PaybillTransactionRegister.isPromptReference("ibs_wifi"));
        assertTrue(PaybillTransactionRegister.isPromptReference("IBS_PPPOE_7f3c"));
        assertTrue(PaybillTransactionRegister.isPromptReference("TV-20261107"));
        assertFalse(PaybillTransactionRegister.isPromptReference("BDK0069"));
        assertFalse(PaybillTransactionRegister.isPromptReference(null));
    }

    @Test
    void settlesOpenLinesIbsHolds() throws Exception {
        PaybillTransactionRegister register = mock(PaybillTransactionRegister.class);
        PaymentShortCodeDirectory shortCodes = mock(PaymentShortCodeDirectory.class);
        TenantRunner tenants = mock(TenantRunner.class);
        UUID adrinold = UUID.randomUUID();
        when(tenants.tenantIdOf("CMP-ADR-001")).thenReturn(adrinold);
        when(shortCodes.ownersOfReceipts(anyCollection())).thenReturn(Map.of("UKHOTSPOT1", "CMP-ADR-001", "UKFEE00001", "PLATFORM_FEE"));
        when(register.soleOwner("4327155")).thenReturn(adrinold);
        PaybillPromptMatcher matcher = new PaybillPromptMatcher(null, register, shortCodes, tenants);

        LocalDateTime now = LocalDateTime.now(java.time.ZoneId.of("Africa/Nairobi"));
        Class<?> lineType = Class.forName(PaybillPromptMatcher.class.getName() + "$OpenLine");
        Constructor<?> line = lineType.getDeclaredConstructor(String.class, String.class, String.class, String.class,
                String.class, LocalDateTime.class);
        line.setAccessible(true);
        List<Object> lines = List.of(
                line.newInstance("UKHOTSPOT1", "IBS_HOTSPOT_5", "4327155", "NEEDS_REVIEW", "UNKNOWN_ACCOUNT", now.minusMinutes(2)),
                line.newInstance("UKFEE00001", "AGR-1", "4327155", "NEW", null, now.minusMinutes(2)),
                line.newInstance("UKLOST0001", "IBS_HOTSPOT_6", "4327155", "NEW", null, now.minusMinutes(45)),
                line.newInstance("UKWAIT0001", "IBS_HOTSPOT_7", "4327155", "NEW", null, now.minusMinutes(5)),
                line.newInstance("UKTYPO0001", "BDK006", "4327155", "NEEDS_REVIEW", "UNKNOWN_ACCOUNT", now.minusMinutes(45)));
        var match = PaybillPromptMatcher.class.getDeclaredMethod("match", List.class);
        match.setAccessible(true);
        int[] counts = (int[]) match.invoke(matcher, lines);

        assertArrayEquals(new int[] {1, 1, 1}, counts);
        verify(register).outcome("UKHOTSPOT1", "RECORDED", null, adrinold);
        verify(register).outcome(eq("UKFEE00001"), eq("PLATFORM_FEE"), isNull(), isNull());
        verify(register).outcome("UKLOST0001", "NEEDS_REVIEW", "PROMPT_NOT_SETTLED", adrinold);
        verify(register, never()).outcome(eq("UKWAIT0001"), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(register, never()).outcome(eq("UKTYPO0001"), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}
