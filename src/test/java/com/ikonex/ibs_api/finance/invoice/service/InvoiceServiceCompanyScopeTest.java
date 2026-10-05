package com.ikonex.ibs_api.finance.invoice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.finance.invoice.dto.ManualInvoiceRequest;
import com.ikonex.ibs_api.finance.invoice.entity.Invoice;
import com.ikonex.ibs_api.finance.invoice.repository.InvoiceRepository;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Chunk B1: own company allowed, other company refused, for invoice reads and writes by id. */
class InvoiceServiceCompanyScopeTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final ScopedQueryService scope = mock(ScopedQueryService.class);
    private final CustomerUserRepository customers = mock(CustomerUserRepository.class);
    private final InvoiceService service = new InvoiceService(invoices, scope, customers,
            mock(PppoeAccountRepository.class), mock(PppoeSubscriptionRepository.class), mock(PppoePackageRepository.class));

    private Invoice adrinoldInvoice() {
        Invoice invoice = Invoice.builder().invoiceNumber("INV-CMP-ADR-001-2026-1").companyId("CMP-ADR-001")
                .amount(new BigDecimal("100.00")).taxAmount(BigDecimal.ZERO).status("UNPAID").build();
        when(invoices.findById(7L)).thenReturn(Optional.of(invoice));
        when(invoices.save(any(Invoice.class))).thenAnswer(call -> call.getArgument(0));
        return invoice;
    }

    @Test
    void ownCompanyInvoiceIsReadableAndPayable() {
        adrinoldInvoice();
        when(scope.resolveEffectiveCompanyScope(null)).thenReturn("cmp-adr-001");
        assertEquals("INV-CMP-ADR-001-2026-1", service.getInvoice(7L).getInvoiceNumber());
        assertEquals("PAID", service.markPaid(7L, "REF1").getStatus());
    }

    @Test
    void anotherCompanysInvoiceIsNotFoundAndNeverChanged() {
        Invoice invoice = adrinoldInvoice();
        when(scope.resolveEffectiveCompanyScope(null)).thenReturn("CMP-BDK-001");
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class, () -> service.getInvoice(7L)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class, () -> service.markPaid(7L, "REF1")).getStatus());
        assertEquals("UNPAID", invoice.getStatus());
        verify(invoices, never()).save(any(Invoice.class));
    }

    @Test
    void sysadminViewingAllCompaniesReadsAnyInvoice() {
        adrinoldInvoice();
        when(scope.resolveEffectiveCompanyScope(null)).thenReturn(null);
        assertEquals("INV-CMP-ADR-001-2026-1", service.getInvoice(7L).getInvoiceNumber());
    }

    @Test
    void anInvoiceCannotBeRaisedForAnotherCompanysCustomer() {
        CustomerUser customer = CustomerUser.builder().idxno(5L).username("jane").companyId("CMP-ADR-001").build();
        when(customers.findById(5L)).thenReturn(Optional.of(customer));
        when(scope.resolveEffectiveCompanyScope(null)).thenReturn("CMP-BDK-001");
        ManualInvoiceRequest request = new ManualInvoiceRequest();
        request.setCustomerIdxno(5L);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class, () -> service.createInvoice(request)).getStatus());
        verify(invoices, never()).save(any(Invoice.class));
    }
}
