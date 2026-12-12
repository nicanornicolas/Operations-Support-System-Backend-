package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentGatewayEventRepository;
import com.ikonex.ibs_api.domain.reconciliation.repository.PaymentIntentRepository;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaReconciliationEntryRepository;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.MpesaTransactionStatusAuditRepository;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tenant isolation in the Daraja Pull reconciliation.
 *
 * pullTransactionsForWindow already pulls each company with its own shortcode and its own
 * consumer credentials, but it then FLATTENS every company's transactions into one list and
 * reconcileWindow matched that list globally by receipt. Correct today only because M-Pesa
 * receipt numbers happen to be globally unique — an external accident, not a control.
 *
 * These tests pin the explicit company scoping that replaces that accident.
 */
class DarajaReconciliationServiceTenantIsolationTest {

    private static final LocalDate DAY = LocalDate.of(2026, 10, 1);
    private static final String BEDAK = "CMP-BDK-001";
    private static final String ADRINOLD = "CMP-ADR-001";

    private CompanyRepository companyRepository;
    private PaymentAccountRepository paymentAccountRepository;
    private TriggerPaymentRepository triggerPaymentRepository;
    private PppoePaymentRepository pppoePaymentRepository;
    private PaymentIntentRepository paymentIntentRepository;
    private PaymentGatewayEventRepository gatewayEventRepository;
    private MpesaReconciliationEntryRepository reconciliationRepository;
    private UUID bedakId = UUID.randomUUID();
    private UUID adrinoldId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        companyRepository = mock(CompanyRepository.class);
        paymentAccountRepository = mock(PaymentAccountRepository.class);
        triggerPaymentRepository = mock(TriggerPaymentRepository.class);
        pppoePaymentRepository = mock(PppoePaymentRepository.class);
        paymentIntentRepository = mock(PaymentIntentRepository.class);
        gatewayEventRepository = mock(PaymentGatewayEventRepository.class);
        reconciliationRepository = mock(MpesaReconciliationEntryRepository.class);

        when(companyRepository.findByIsActiveTrue()).thenReturn(List.of(
                company(BEDAK, bedakId), company(ADRINOLD, adrinoldId)));
        when(triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(any(), any()))
                .thenReturn(List.of());
        when(pppoePaymentRepository.findByStatusAndCreatedAtBetween(any(), any(), any()))
                .thenReturn(List.of());
        when(paymentIntentRepository.findByCheckoutRequestIdIn(any())).thenReturn(List.of());
        when(gatewayEventRepository.findByReceiptNumberIn(any())).thenReturn(List.of());
        when(reconciliationRepository.findByReconciliationDateAndReceiptNo(any(), anyString()))
                .thenReturn(Optional.empty());
    }

    private static Company company(String code, UUID id) {
        Company company = new Company();
        company.setId(id);
        company.setCode(code);
        return company;
    }

    private PaymentAccount registeredAccount(String companyCode, String shortCode) {
        PaymentAccount account = new PaymentAccount();
        account.setId(UUID.randomUUID());
        account.setShortCode(shortCode);
        account.setAccountType(PaymentAccountType.PAYBILL);
        account.setCompany(company(companyCode, UUID.randomUUID()));
        account.setPullRegistrationStatus(DarajaPullRegistrationService.STATUS_REGISTERED);
        account.setIsActive(true);
        return account;
    }

    private TriggerPayment payment(String receipt, String companyCode) {
        TriggerPayment payment = new TriggerPayment();
        payment.setId(UUID.randomUUID());
        payment.setMpesaReceipt(receipt);
        payment.setCompanyId(companyCode);
        payment.setCustomerNumber("254712345678");
        payment.setAmount(BigDecimal.TEN);
        payment.setStatus("COMPLETED");
        return payment;
    }

    private DarajaReconciliationService service() {
        return new DarajaReconciliationService(
                mock(MpesaService.class),
                new MpesaConfig(),
                mock(WebClient.Builder.class),
                new ObjectMapper(),
                pppoePaymentRepository,
                triggerPaymentRepository,
                companyRepository,
                paymentAccountRepository,
                mock(MpesaTransactionStatusAuditRepository.class),
                reconciliationRepository,
                paymentIntentRepository,
                gatewayEventRepository,
                mock(DarajaAutoHealService.class),
                mock(CustomerRepository.class),
                mock(CustomerUserRepository.class),
                mock(NetPackageRepository.class),
                mock(AccountingService.class),
                mock(AccountPostingRepository.class));
    }

    // ── attribution survives the flattening ──────────────────────────────────

    @Test
    void aParsedTransactionCarriesTheCompanyItWasPulledFor() {
        // parseTransactions is private and reached through pullTransactionsForCompany;
        // assert the record shape that makes attribution possible at all.
        var record = new DarajaReconciliationService.DarajaTransaction(
                BEDAK, "RCP1", "ws_CO_1", BigDecimal.TEN, null, "254712345678", null, "{}");

        assertEquals(BEDAK, record.companyCode(),
                "without the owning company, flattening the per-company pulls loses attribution");
        assertEquals("RCP1", record.receiptNo());
    }

    // ── a receipt owned by another company must never match ─────────────────

    @Test
    void aDarajaTransactionDoesNotMatchAPaymentBelongingToAnotherCompany() {
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of());
        // Bedak's shortcode returns a receipt that exists on an ADRINOLD payment.
        TriggerPayment adrinoldPayment = payment("SHARED001", ADRINOLD);
        when(triggerPaymentRepository.findByMpesaReceipt("SHARED001")).thenReturn(Optional.of(adrinoldPayment));
        when(pppoePaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());

        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.mockito.Mockito.doReturn(List.of(new DarajaReconciliationService.DarajaTransaction(
                        BEDAK, "SHARED001", "ws_CO_1", BigDecimal.TEN, null,
                        "254712345678", null, "{}")))
                .when(service).pullTransactionsForWindow(any(), any());

        service.reconcileWindow(DAY);

        var captor = org.mockito.ArgumentCaptor.forClass(MpesaReconciliationEntry.class);
        verify(reconciliationRepository).save(captor.capture());
        assertEquals("UNMATCHED_IN_IBS", captor.getValue().getOutcome(),
                "a Bedak pull must not settle an Adrinold payment, even on an identical receipt");
        assertEquals(BEDAK, captor.getValue().getCompanyId());
    }

    @Test
    void aTransactionMatchesItsOwnCompanysPayment() {
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of());
        when(triggerPaymentRepository.findByMpesaReceipt("OWNED001"))
                .thenReturn(Optional.of(payment("OWNED001", BEDAK)));
        when(pppoePaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());

        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.mockito.Mockito.doReturn(List.of(new DarajaReconciliationService.DarajaTransaction(
                        BEDAK, "OWNED001", "ws_CO_1", BigDecimal.TEN, null,
                        "254712345678", null, "{}")))
                .when(service).pullTransactionsForWindow(any(), any());

        service.reconcileWindow(DAY);

        var captor = org.mockito.ArgumentCaptor.forClass(MpesaReconciliationEntry.class);
        verify(reconciliationRepository).save(captor.capture());
        assertEquals("MATCHED", captor.getValue().getOutcome());
    }

    // ── no false mismatches for unregistered shortcodes ─────────────────────

    @Test
    void paymentsFromAnUnregisteredCompanyAreNotReportedAsMismatches() {
        // No registered account at all: Safaricom Pull returns nothing, so every settled
        // payment "in IBS but not in Daraja" would be a phantom finding.
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of());
        TriggerPayment bedakPayment = payment("PHANTOM1", BEDAK);
        when(triggerPaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());
        when(triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(any(), any()))
                .thenReturn(List.of(bedakPayment));

        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.mockito.Mockito.doReturn(List.of()).when(service).pullTransactionsForWindow(any(), any());

        var summary = service.reconcileWindow(DAY);

        assertEquals(0, summary.unmatchedInDaraja(),
                "an unregistered shortcode makes every payment look unmatched; reporting that is noise");
        assertEquals(0, summary.totalIbs(), "un-attributable payments are excluded from the IBS total too");
        verify(reconciliationRepository, never()).save(any());
    }

    @Test
    void paymentsFromARegisteredCompanyStillReportRealMismatches() {
        when(paymentAccountRepository.findByIsActiveTrue())
                .thenReturn(List.of(registeredAccount(BEDAK, "600000")));
        when(triggerPaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());
        when(triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(any(), any()))
                .thenReturn(List.of(payment("REALGAP1", BEDAK)));

        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.mockito.Mockito.doReturn(List.of()).when(service).pullTransactionsForWindow(any(), any());

        var summary = service.reconcileWindow(DAY);

        assertEquals(1, summary.unmatchedInDaraja(),
                "with the shortcode registered, a payment absent from Pull IS a real finding");
        assertEquals(1, summary.totalIbs());
    }

    @Test
    void registrationStatusIsScopedPerPaymentAccountNotPerCompany() {
        PaymentAccount bedak = registeredAccount(BEDAK, "600000");
        PaymentAccount adrinold = registeredAccount(ADRINOLD, "600001");
        adrinold.setPullRegistrationStatus(null); // never attempted
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of(bedak, adrinold));
        when(triggerPaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());
        when(triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(any(), any()))
                .thenReturn(List.of(payment("GAPCMP001", BEDAK), payment("GAPADR001", ADRINOLD)));

        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.mockito.Mockito.doReturn(List.of()).when(service).pullTransactionsForWindow(any(), any());

        var summary = service.reconcileWindow(DAY);

        assertEquals(1, summary.unmatchedInDaraja(),
                "registering Bedak must not start reporting Adrinold's payments as Daraja mismatches");
        assertEquals(1, summary.totalIbs());
    }

    // ── entries are attributed ──────────────────────────────────────────────

    @Test
    void everyEntryWrittenByTheSweepCarriesItsCompany() {
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of());
        when(triggerPaymentRepository.findByMpesaReceipt("ATTR001"))
                .thenReturn(Optional.of(payment("ATTR001", ADRINOLD)));
        when(pppoePaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());

        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.mockito.Mockito.doReturn(List.of(new DarajaReconciliationService.DarajaTransaction(
                        ADRINOLD, "ATTR001", "ws_CO_1", BigDecimal.TEN, null,
                        "254712345678", null, "{}")))
                .when(service).pullTransactionsForWindow(any(), any());

        service.reconcileWindow(DAY);

        var captor = org.mockito.ArgumentCaptor.forClass(MpesaReconciliationEntry.class);
        verify(reconciliationRepository).save(captor.capture());
        assertEquals(ADRINOLD, captor.getValue().getCompanyId(),
                "without this, safaricomCheck cannot tell whose cross-check it is reporting");
    }

    @Test
    void anUnknownPaymentAccountKeepsItsPreviousCompanyRatherThanBeingNulled() {
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of());
        when(triggerPaymentRepository.findByMpesaReceipt("KEEP001"))
                .thenReturn(Optional.of(payment("KEEP001", ADRINOLD)));
        when(pppoePaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());

        MpesaReconciliationEntry existing = new MpesaReconciliationEntry();
        existing.setReceiptNo("KEEP001");
        existing.setCompanyId(ADRINOLD);
        when(reconciliationRepository.findByReconciliationDateAndReceiptNo(any(), anyString()))
                .thenReturn(Optional.of(existing));

        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.mockito.Mockito.doReturn(List.of(new DarajaReconciliationService.DarajaTransaction(
                        ADRINOLD, "KEEP001", "ws_CO_1", BigDecimal.TEN, null,
                        "254712345678", null, "{}")))
                .when(service).pullTransactionsForWindow(any(), any());

        service.reconcileWindow(DAY);

        assertEquals(ADRINOLD, existing.getCompanyId());
    }

    // ── one company's run touches only that company ──────────────────────────

    @Test
    void aSingleCompanyRunPullsAndReportsOnlyThatCompany() {
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of(
                registeredAccount(BEDAK, "4328053"), registeredAccount(ADRINOLD, "4327155")));
        // both companies have a settled payment that Daraja does not list
        when(triggerPaymentRepository.findByIssuccessfullTrueAndDatecreatedBetween(any(), any()))
                .thenReturn(List.of(payment("BDK1", BEDAK), payment("ADR1", ADRINOLD)));
        when(triggerPaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());

        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.mockito.Mockito.doReturn(List.of()).when(service).pullTransactionsForWindow(any(), any(), any());

        var summary = service.reconcileWindow(DAY, BEDAK);

        // only Bedak's short code is pulled, never the all-companies pull
        verify(service).pullTransactionsForWindow(any(), any(), org.mockito.ArgumentMatchers.eq(BEDAK));
        verify(service, never()).pullTransactionsForWindow(any(), any());
        // Adrinold's payment is neither counted nor reported in Bedak's run
        assertEquals(1, summary.totalIbs());
        assertEquals(1, summary.unmatchedInDaraja());
        org.mockito.ArgumentCaptor<com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry> saved =
                org.mockito.ArgumentCaptor.forClass(com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry.class);
        verify(reconciliationRepository).save(saved.capture());
        assertEquals("BDK1", saved.getValue().getReceiptNo());
    }

    // ── a paybill shared by several companies ───────────────────────────────

    private static final String BEESMART_B = "CMP-BST-002";
    private static final String BEESMART_C = "CMP-BST-003";

    private DarajaReconciliationService sharedService(java.util.Map<String, String> owners, String... pulledFor) {
        when(companyRepository.findByIsActiveTrue()).thenReturn(List.of(company(BEESMART_B, UUID.randomUUID()),
                company(BEESMART_C, UUID.randomUUID())));
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of());
        when(pppoePaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());
        var directory = mock(com.ikonex.ibs_api.domain.company.service.PaymentShortCodeDirectory.class);
        when(directory.sharedPaybillGroups()).thenReturn(java.util.Map.of(
                BEESMART_B, List.of(BEESMART_B, BEESMART_C), BEESMART_C, List.of(BEESMART_B, BEESMART_C)));
        when(directory.ownersOfReceipts(any())).thenReturn(owners);
        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.springframework.test.util.ReflectionTestUtils.setField(service, "shortCodes", directory);
        List<DarajaReconciliationService.DarajaTransaction> statement = new java.util.ArrayList<>();
        for (String company : pulledFor) {
            for (String receipt : List.of("BEE_C_1", "NOBODY_1", "FEE_1")) {
                statement.add(new DarajaReconciliationService.DarajaTransaction(company, receipt, null,
                        BigDecimal.TEN, null, "254712345678", null, "{}"));
            }
        }
        org.mockito.Mockito.doReturn(statement).when(service).pullTransactionsForWindow(any(), any(), anyString());
        org.mockito.Mockito.doReturn(statement).when(service).pullTransactionsForWindow(any(), any());
        return service;
    }

    private List<MpesaReconciliationEntry> saved() {
        var captor = org.mockito.ArgumentCaptor.forClass(MpesaReconciliationEntry.class);
        verify(reconciliationRepository, org.mockito.Mockito.atLeast(0)).save(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void onASharedPaybillEachCompanyReconcilesOnlyItsOwnReceipts() {
        when(triggerPaymentRepository.findByMpesaReceipt("BEE_C_1")).thenReturn(Optional.of(payment("BEE_C_1", BEESMART_C)));
        var owners = java.util.Map.of("BEE_C_1", BEESMART_C, "FEE_1", "PLATFORM_FEE");

        // Beesmart B's run sees the whole statement: C's receipt is C's; the unclaimed one is B's to report
        // (B is first in the group); the system fee receipt is nobody's sales
        var summaryB = sharedService(owners, BEESMART_B).reconcileWindow(DAY, BEESMART_B);
        List<MpesaReconciliationEntry> entries = saved();
        assertEquals(1, entries.size());
        assertEquals("NOBODY_1", entries.get(0).getReceiptNo());
        assertEquals(BEESMART_B, entries.get(0).getCompanyId());
        assertEquals("UNMATCHED_IN_IBS", entries.get(0).getOutcome());
        assertTrue(entries.get(0).getResolutionNotes().contains("shared by"), entries.get(0).getResolutionNotes());
        assertEquals(1, summaryB.unmatchedInIbs());
    }

    @Test
    void theCompanyWhoseReceiptItIsMatchesItAndTheUnclaimedOneIsNotReportedTwice() {
        when(triggerPaymentRepository.findByMpesaReceipt("BEE_C_1")).thenReturn(Optional.of(payment("BEE_C_1", BEESMART_C)));
        var owners = java.util.Map.of("BEE_C_1", BEESMART_C, "FEE_1", "PLATFORM_FEE");

        var summaryC = sharedService(owners, BEESMART_C).reconcileWindow(DAY, BEESMART_C);
        List<MpesaReconciliationEntry> entries = saved();
        assertEquals(1, entries.size());
        assertEquals("BEE_C_1", entries.get(0).getReceiptNo());
        assertEquals("MATCHED", entries.get(0).getOutcome());
        assertEquals(BEESMART_C, entries.get(0).getCompanyId());
        assertEquals(0, summaryC.unmatchedInIbs());
    }

    @Test
    void inOneRunForAllCompaniesTheSharedStatementCountsOnceAndGoesToItsOwner() {
        when(triggerPaymentRepository.findByMpesaReceipt("BEE_C_1")).thenReturn(Optional.of(payment("BEE_C_1", BEESMART_C)));
        var owners = java.util.Map.of("BEE_C_1", BEESMART_C, "FEE_1", "PLATFORM_FEE");

        // pulled once for B and once for C: two copies of every line
        sharedService(owners, BEESMART_B, BEESMART_C).reconcileWindow(DAY);
        List<MpesaReconciliationEntry> entries = saved();
        assertEquals(2, entries.size());
        var matched = entries.stream().filter(e -> "BEE_C_1".equals(e.getReceiptNo())).findFirst().orElseThrow();
        assertEquals("MATCHED", matched.getOutcome());
        assertEquals(BEESMART_C, matched.getCompanyId());
    }

    @Test
    void aSystemFeePaidIntoAnUnsharedPaybillIsNotTheCompanysUnmatchedSale() {
        when(paymentAccountRepository.findByIsActiveTrue()).thenReturn(List.of());
        when(triggerPaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());
        when(pppoePaymentRepository.findByMpesaReceipt(anyString())).thenReturn(Optional.empty());
        var directory = mock(com.ikonex.ibs_api.domain.company.service.PaymentShortCodeDirectory.class);
        when(directory.sharedPaybillGroups()).thenReturn(java.util.Map.of());
        when(directory.ownersOfReceipts(any())).thenReturn(java.util.Map.of("FEE_9", "PLATFORM_FEE"));
        DarajaReconciliationService service = org.mockito.Mockito.spy(service());
        org.springframework.test.util.ReflectionTestUtils.setField(service, "shortCodes", directory);
        org.mockito.Mockito.doReturn(List.of(new DarajaReconciliationService.DarajaTransaction(BEDAK, "FEE_9", null,
                BigDecimal.TEN, null, "254712345678", null, "{}"))).when(service).pullTransactionsForWindow(any(), any());

        var summary = service.reconcileWindow(DAY);

        assertEquals(0, summary.unmatchedInIbs());
        verify(reconciliationRepository, never()).save(any());
    }
}
