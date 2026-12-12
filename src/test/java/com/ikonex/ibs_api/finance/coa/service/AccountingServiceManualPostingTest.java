package com.ikonex.ibs_api.finance.coa.service;

import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import com.ikonex.ibs_api.finance.coa.entity.ChartOfAccount;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.repository.ChartOfAccountRepository;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountingServiceManualPostingTest {

    private AccountPostingRepository postingRepository;
    private ChartOfAccountRepository accountRepository;
    private AccountingService service;

    @BeforeEach
    void setUp() {
        postingRepository = mock(AccountPostingRepository.class);
        accountRepository = mock(ChartOfAccountRepository.class);
        service = new AccountingService(postingRepository, accountRepository,
                mock(CustomerRepository.class), mock(ScopedQueryService.class),
                mock(com.ikonex.ibs_api.domain.investor.service.RevenueAllocationEngine.class));
        when(accountRepository.findByCode(anyString()))
                .thenReturn(Optional.of(ChartOfAccount.builder().code("X").name("x").build()));
    }

    private FinancialDimensions dims() {
        return FinancialDimensions.builder()
                .companyId("CMP-TST-001")
                .stationId(3L)
                .routerId(7L)
                .customerId(42L)
                .serviceType("PPPOE")
                .transactionId(UUID.randomUUID())
                .build();
    }

    private AccountPosting postingOf(List<AccountPosting> rows, String code) {
        return rows.stream().filter(r -> code.equals(r.getAccountCode())).findFirst().orElseThrow();
    }

    @Test
    void cashPaymentPostsDebit1130Credit4200Balanced() {
        UUID sourceId = UUID.randomUUID();
        service.postManualPayment(sourceId, "MANUAL_CASH", new BigDecimal("1500.00"), dims(), "1130", "4200");

        ArgumentCaptor<List<AccountPosting>> captor = ArgumentCaptor.forClass(List.class);
        verify(postingRepository).saveAll(captor.capture());
        List<AccountPosting> rows = captor.getValue();
        assertEquals(2, rows.size());

        AccountPosting debitLeg = postingOf(rows, "1130");
        AccountPosting creditLeg = postingOf(rows, "4200");
        assertEquals(new BigDecimal("1500.00"), debitLeg.getAmount());
        assertEquals(new BigDecimal("-1500.00"), creditLeg.getAmount());
        assertEquals("MANUAL_CASH", debitLeg.getSourceType());
        assertEquals(sourceId, debitLeg.getSourceId());
        for (AccountPosting p : rows) {
            assertEquals("CMP-TST-001", p.getCompanyId());
            assertEquals(42L, p.getCustomerId());
            assertEquals(3L, p.getStationId());
        }
        BigDecimal sum = rows.stream().map(AccountPosting::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, sum.compareTo(BigDecimal.ZERO));
    }

    @Test
    void bankPaymentPostsDebit1120Credit4200() {
        UUID sourceId = UUID.randomUUID();
        service.postManualPayment(sourceId, "MANUAL_BANK", BigDecimal.TEN, dims(), "1120", "4200");

        ArgumentCaptor<List<AccountPosting>> captor = ArgumentCaptor.forClass(List.class);
        verify(postingRepository).saveAll(captor.capture());
        List<AccountPosting> rows = captor.getValue();
        assertEquals(2, rows.size());
        assertEquals("1120", postingOf(rows, "1120").getAccountCode());
        assertEquals("4200", postingOf(rows, "4200").getAccountCode());
    }

    @Test
    void hotspotVoucherBatchPostsDebit1130Credit4100() {
        UUID sourceId = UUID.randomUUID();
        service.postManualPayment(sourceId, "MANUAL_VOUCHER", new BigDecimal("5000.00"), dims(), "1130", "4100");

        ArgumentCaptor<List<AccountPosting>> captor = ArgumentCaptor.forClass(List.class);
        verify(postingRepository).saveAll(captor.capture());
        List<AccountPosting> rows = captor.getValue();
        assertEquals(2, rows.size());
        assertEquals("1130", postingOf(rows, "1130").getAccountCode());
        assertEquals("4100", postingOf(rows, "4100").getAccountCode());
    }

    @Test
    void secondCallSkippedWhenDebitLegAlreadyPosted() {
        UUID sourceId = UUID.randomUUID();
        when(postingRepository.existsBySourceTypeAndSourceIdAndAccountCode("MANUAL_CASH", sourceId, "1130"))
                .thenReturn(true);
        service.postManualPayment(sourceId, "MANUAL_CASH", BigDecimal.TEN, dims(), "1130", "4200");
        verify(postingRepository, never()).saveAll(any());
    }

    @Test
    void missingChartOfAccountFailsClosed() {
        when(accountRepository.findByCode("1130")).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class, () ->
                service.postManualPayment(UUID.randomUUID(), "MANUAL_CASH", BigDecimal.TEN, dims(), "1130", "4200"));
    }
}