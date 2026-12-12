package com.ikonex.ibs_api.finance.coa.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import com.ikonex.ibs_api.finance.coa.entity.ChartOfAccount;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.repository.ChartOfAccountRepository;
import com.ikonex.ibs_api.finance.expense.entity.Expense;
import com.ikonex.ibs_api.finance.expense.enums.ExpenseCategory;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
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

class AccountingServiceDimensionsTest {

    private AccountPostingRepository postingRepository;
    private ChartOfAccountRepository accountRepository;
    private CustomerRepository customerRepository;
    private com.ikonex.ibs_api.domain.investor.service.RevenueAllocationEngine allocationEngine;
    private AccountingService service;

    @BeforeEach
    void setUp() {
        postingRepository = mock(AccountPostingRepository.class);
        accountRepository = mock(ChartOfAccountRepository.class);
        customerRepository = mock(CustomerRepository.class);
        allocationEngine = mock(com.ikonex.ibs_api.domain.investor.service.RevenueAllocationEngine.class);
        service = new AccountingService(postingRepository, accountRepository, customerRepository,
                mock(ScopedQueryService.class), allocationEngine);
        when(accountRepository.findByCode(anyString()))
                .thenReturn(Optional.of(ChartOfAccount.builder().code("X").name("x").build()));
    }

    @Test
    void postHotspotReceiptFailsClosedOnNullCompany() {
        TriggerPayment payment = TriggerPayment.builder()
                .id(UUID.randomUUID())
                .amount(BigDecimal.TEN)
                .build();
        assertThrows(ApiException.class, () -> service.postMpesaReceipt(payment, BigDecimal.TEN, "RCPT1"));
        verify(postingRepository, never()).saveAll(any());
    }

    @Test
    void postHotspotReceiptStampsCompanyOnBothLegs() {
        TriggerPayment payment = TriggerPayment.builder()
                .id(UUID.randomUUID())
                .companyId("CMP-ADR-001")
                .stationId(7L)
                .routerId(99L)
                .build();
        service.postMpesaReceipt(payment, BigDecimal.TEN, "RCPT2");

        ArgumentCaptor<List<AccountPosting>> captor = ArgumentCaptor.forClass(List.class);
        verify(postingRepository).saveAll(captor.capture());
        assertEquals(2, captor.getValue().size());
        for (AccountPosting posting : captor.getValue()) {
            assertEquals("CMP-ADR-001", posting.getCompanyId());
            assertEquals(7L, posting.getStationId());
            assertEquals(99L, posting.getRouterId());
        }
    }

    @Test
    void aPaymentThroughAnOwnedRouterIsCreditedToItsOwnerAndAgreement() {
        UUID investor = UUID.randomUUID();
        UUID agreement = UUID.randomUUID();
        when(allocationEngine.getOwnershipRecord(org.mockito.ArgumentMatchers.eq(99L), any()))
                .thenReturn(Optional.of(com.ikonex.ibs_api.domain.investor.entity.RouterOwnershipHistory.builder()
                        .routerId(99L).investorId(investor).agreementId(agreement).build()));
        TriggerPayment payment = TriggerPayment.builder()
                .id(UUID.randomUUID()).companyId("CMP-ADR-001").stationId(7L).routerId(99L).build();

        service.postMpesaReceipt(payment, BigDecimal.TEN, "RCPT3");

        ArgumentCaptor<List<AccountPosting>> captor = ArgumentCaptor.forClass(List.class);
        verify(postingRepository).saveAll(captor.capture());
        for (AccountPosting posting : captor.getValue()) {
            assertEquals(investor, posting.getInvestorId());
            assertEquals(agreement, posting.getInvestorAgreementId());
        }
    }

    @Test
    void aPaymentThroughARouterWithNoOwnerStaysWithTheCompany() {
        when(allocationEngine.getOwnershipRecord(any(), any())).thenReturn(Optional.empty());
        TriggerPayment payment = TriggerPayment.builder()
                .id(UUID.randomUUID()).companyId("CMP-ADR-001").stationId(7L).routerId(99L).build();

        service.postMpesaReceipt(payment, BigDecimal.TEN, "RCPT4");

        ArgumentCaptor<List<AccountPosting>> captor = ArgumentCaptor.forClass(List.class);
        verify(postingRepository).saveAll(captor.capture());
        for (AccountPosting posting : captor.getValue()) {
            org.junit.jupiter.api.Assertions.assertNull(posting.getInvestorId());
            org.junit.jupiter.api.Assertions.assertNull(posting.getInvestorAgreementId());
        }
    }

    @Test
    void postExpenseFailsClosedOnNullCompany() {
        Expense expense = Expense.builder()
                .id(UUID.randomUUID())
                .amount(BigDecimal.TEN)
                .description("faulty")
                .category(ExpenseCategory.UTILITIES)
                .expenseDate(LocalDate.now())
                .build();
        assertThrows(ApiException.class, () -> service.postExpense(expense));
        verify(postingRepository, never()).saveAll(any());
    }

    @Test
    void postExpenseStampsCompanyAndConvertedStationOnBothLegs() {
        Expense expense = Expense.builder()
                .id(UUID.randomUUID())
                .amount(BigDecimal.TEN)
                .description("power bill")
                .category(ExpenseCategory.UTILITIES)
                .expenseDate(LocalDate.now())
                .companyId("CMP-BSM-001")
                .stationId("3")
                .build();
        service.postExpense(expense);

        ArgumentCaptor<List<AccountPosting>> captor = ArgumentCaptor.forClass(List.class);
        verify(postingRepository).saveAll(captor.capture());
        assertEquals(2, captor.getValue().size());
        for (AccountPosting posting : captor.getValue()) {
            assertEquals("CMP-BSM-001", posting.getCompanyId());
            assertEquals(3L, posting.getStationId());
        }
    }

    @Test
    void postLegacyPppoeReceiptResolvesCompanyFromAccount() {
        PppoeAccount account = new PppoeAccount();
        account.setCompanyId("CMP-BDK-001");
        account.setStationId(4L);
        PppoePayment payment = PppoePayment.builder()
                .id(UUID.randomUUID())
                .amount(BigDecimal.TEN)
                .account(account)
                .build();
        service.postMpesaReceipt(payment);

        ArgumentCaptor<List<AccountPosting>> captor = ArgumentCaptor.forClass(List.class);
        verify(postingRepository).saveAll(captor.capture());
        assertEquals(2, captor.getValue().size());
        for (AccountPosting posting : captor.getValue()) {
            assertEquals("CMP-BDK-001", posting.getCompanyId());
            assertEquals(4L, posting.getStationId());
        }
    }

    @Test
    void postLegacyPppoeReceiptFailsClosedWhenCompanyUnresolvable() {
        PppoePayment payment = PppoePayment.builder()
                .id(UUID.randomUUID())
                .amount(BigDecimal.TEN)
                .customerId(UUID.randomUUID())
                .build();
        when(customerRepository.findByCustomerId(any(UUID.class))).thenReturn(Optional.empty());
        assertThrows(ApiException.class, () -> service.postMpesaReceipt(payment));
        verify(postingRepository, never()).saveAll(any());
    }
}