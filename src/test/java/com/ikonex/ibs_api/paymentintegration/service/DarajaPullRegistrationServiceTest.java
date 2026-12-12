package com.ikonex.ibs_api.paymentintegration.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B4 — Daraja Pull registration.
 *
 * The behaviour that matters is negative: a shortcode that cannot be registered must
 * NEVER propagate. Onboarding a tenant and booting the application both depend on this
 * call returning normally, and only a recorded FAILED state may result.
 *
 * The HTTP call is stubbed so these tests assert the decision and recording logic, not
 * WebClient's plumbing; the request shape is pinned separately by reading the source
 * contract in callRegister.
 */
class DarajaPullRegistrationServiceTest {

    private PaymentAccountRepository repository;
    private DarajaPullRegisterClient client;
    private DarajaPullRegistrationService service;
    private UUID accountId;

    private DarajaPullRegistrationService newService(boolean autoOnStartup) {
        return new DarajaPullRegistrationService(new ObjectMapper(), client, repository, autoOnStartup);
    }

    @BeforeEach
    void setUp() {
        repository = mock(PaymentAccountRepository.class);
        client = mock(DarajaPullRegisterClient.class);
        service = newService(true);
        accountId = UUID.randomUUID();
    }

    private void safaricomResponds(String body) {
        doReturn(body).when(client).register(any(), any());
    }

    private PaymentAccount account(String shortCode) {
        PaymentAccount account = new PaymentAccount();
        account.setId(accountId);
        account.setShortCode(shortCode);
        account.setAccountType(PaymentAccountType.PAYBILL);
        account.setIsActive(true);
        return account;
    }

    // ── outcome classification ───────────────────────────────────────────────

    @Test
    void aZeroResponseCodeIsRegistered() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseCode\":\"0\",\"ResponseDescription\":\"Success\"}");

        var result = service.register(accountId, "SYSTEM", "0722000000");

        assertEquals(DarajaPullRegistrationService.STATUS_REGISTERED, result.status());
        assertTrue(result.succeeded());
        assertEquals(DarajaPullRegistrationService.STATUS_REGISTERED, account.getPullRegistrationStatus());
        assertNotNull(account.getPullRegisteredAt());
    }

    @Test
    void aNonZeroResponseCodeIsFailed() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseCode\":\"1002\",\"ResponseDescription\":\"Auth error\"}");

        var result = service.register(accountId, "SYSTEM", "0722000000");

        assertEquals(DarajaPullRegistrationService.STATUS_FAILED, result.status());
        assertFalse(result.succeeded());
    }

    @Test
    void aRepeatRegisterIsTreatedAsSuccessNotFailure() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseCode\":\"1005\","
                + "\"ResponseDescription\":\"Shortcode is already registered\"}");

        var result = service.register(accountId, "SYSTEM", "0722000000");

        assertEquals(DarajaPullRegistrationService.STATUS_ALREADY_REGISTERED, result.status());
        assertTrue(result.succeeded(),
                "Safaricom rejects a repeat register; treating that as FAILED would flip a healthy "
                        + "account to broken on every boot");
    }

    @Test
    void anUnparseableResponseIsFailedRatherThanAssumedSuccessful() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("<html>gateway timeout</html>");

        var result = service.register(accountId, "SYSTEM", "0722000000");

        assertEquals(DarajaPullRegistrationService.STATUS_FAILED, result.status());
    }

    // ── never propagate ──────────────────────────────────────────────────────

    @Test
    void aMissingPaymentAccountIsRecordedAsFailedAndDoesNotThrow() {
        when(repository.findById(accountId)).thenReturn(Optional.empty());

        var result = service.register(accountId, "SYSTEM", "0722000000");

        assertEquals(DarajaPullRegistrationService.STATUS_FAILED, result.status());
        assertFalse(result.succeeded());
    }

    @Test
    void aTransportFailureIsRecordedAsFailedAndDoesNotThrow() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        doThrow(new RuntimeException("connection refused"))
                .when(client).register(any(), any());

        var result = service.register(accountId, "SYSTEM", "0722000000");

        assertEquals(DarajaPullRegistrationService.STATUS_FAILED, result.status());
        assertNotNull(account.getPullRegistrationError());
        assertTrue(account.getPullRegistrationError().contains("connection refused"));
    }

    @Test
    void aSuccessClearsAPreviousError() {
        PaymentAccount account = account("600000");
        account.setPullRegistrationStatus(DarajaPullRegistrationService.STATUS_FAILED);
        account.setPullRegistrationError("connection refused");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseCode\":\"0\"}");

        service.register(accountId, "SYSTEM", "0722000000");

        assertNull(account.getPullRegistrationError(),
                "a success must not leave a stale error on the row for the next reader to misread");
    }

    // ── actor attribution ────────────────────────────────────────────────────

    @Test
    void theRecordedActorIsTheOneSupplied() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseCode\":\"0\"}");

        service.register(accountId, "alice", "0722000000");

        assertEquals("alice", account.getPullRegisteredBy());
    }

    @Test
    void aBlankActorFallsBackToSystem() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseCode\":\"0\"}");

        service.register(accountId, "  ", "0722000000");

        assertEquals("SYSTEM", account.getPullRegisteredBy());
    }

    // ── retry selection ──────────────────────────────────────────────────────

    @Test
    void onlyUnregisteredAndFailedAccountsAreRetried() {
        PaymentAccount never = account("1");
        never.setPullRegistrationStatus(null);
        never.setPullNominatedNumber("0722000000");
        PaymentAccount failed = account("2");
        failed.setPullRegistrationStatus(DarajaPullRegistrationService.STATUS_FAILED);
        failed.setPullNominatedNumber("0722000000");
        PaymentAccount noNumber = account("5");
        noNumber.setPullRegistrationStatus(null);
        PaymentAccount registered = account("3");
        registered.setPullRegistrationStatus(DarajaPullRegistrationService.STATUS_REGISTERED);
        PaymentAccount alreadyRegistered = account("4");
        alreadyRegistered.setPullRegistrationStatus(DarajaPullRegistrationService.STATUS_ALREADY_REGISTERED);
        when(repository.findByIsActiveTrue())
                .thenReturn(List.of(never, failed, registered, alreadyRegistered, noNumber));
        when(repository.findById(any())).thenReturn(Optional.empty());

        assertEquals(2, service.registerUnregistered("SYSTEM"),
                "re-registering a registered shortcode is an error at Safaricom, so REGISTERED "
                        + "and ALREADY_REGISTERED must be skipped");
    }

    @Test
    void retryingSendsNoRequestForAnAlreadyRegisteredAccount() {
        PaymentAccount registered = account("600000");
        registered.setPullRegistrationStatus(DarajaPullRegistrationService.STATUS_REGISTERED);
        when(repository.findByIsActiveTrue()).thenReturn(List.of(registered));

        assertEquals(0, service.registerUnregistered("SYSTEM"));

        verify(client, never()).register(any(), any());
    }

    // ── the gate: registration must not call Safaricom unless explicitly enabled ──

    @Test
    void startupRegistrationIsSkippedWhenTheGateIsOff() {
        when(repository.findByIsActiveTrue()).thenReturn(List.of(account("600000")));

        assertEquals(0, newService(false).registerUnregisteredIfEnabled("SYSTEM"));

        verify(client, never()).register(any(), any());
    }

    @Test
    void startupRegistrationSendsNothingBecauseItHasNoNominatedNumber() {
        when(repository.findByIsActiveTrue()).thenReturn(List.of(account("600000")));
        when(repository.findById(any())).thenReturn(Optional.of(account("600000")));

        newService(true).registerUnregisteredIfEnabled("SYSTEM");

        verify(client, never()).register(any(), any());
        verify(repository, never()).save(any());
    }

    // ── Safaricom's documented request and answers ──────────────────────────

    @Test
    void theNumberStoredOnTheAccountIsUsedWhenNoneIsGiven() {
        PaymentAccount account = account("600000");
        account.setPullNominatedNumber("0722000000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseStatus\":\"1000\"}");

        assertEquals(DarajaPullRegistrationService.STATUS_REGISTERED, service.register(accountId, "alice").status());
        verify(client).register(account, "0722000000");
    }

    @Test
    void aNewNumberIsKeptOnTheAccount() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseStatus\":\"1000\"}");

        service.register(accountId, "alice", "0711 000 111");

        assertEquals("0711000111", account.getPullNominatedNumber());
    }

    @Test
    void registeringARegisteredShortcodeAgainConfirmsIt() {
        PaymentAccount account = account("600000");
        account.setPullNominatedNumber("0722000000");
        account.setPullRegistrationStatus(DarajaPullRegistrationService.STATUS_REGISTERED);
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        safaricomResponds("{\"ResponseStatus\":\"1001\",\"ResponseDescription\":\"ShortCode already Registered\"}");

        var result = service.register(accountId, "alice");

        assertEquals(DarajaPullRegistrationService.STATUS_ALREADY_REGISTERED, result.status());
        assertEquals(DarajaPullRegistrationService.STATUS_ALREADY_REGISTERED, account.getPullRegistrationStatus());
        org.junit.jupiter.api.Assertions.assertNotNull(account.getPullRegisteredAt());
    }

    @Test
    void withoutANominatedNumberNothingIsSentOrRecorded() {
        when(repository.findById(accountId)).thenReturn(Optional.of(account("600000")));

        var result = service.register(accountId, "alice", "  ");

        assertEquals(DarajaPullRegistrationService.STATUS_SKIPPED, result.status());
        assertEquals(DarajaPullRegistrationService.STATUS_SKIPPED, service.register(accountId, "alice", "abc").status());
        verify(client, never()).register(any(), any());
        verify(repository, never()).save(any());
    }

    @Test
    void theNominatedNumberIsSentWithoutSpacesOrPlus() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseStatus\":\"1000\",\"ResponseDescription\":\"Shortcode Registered Successfully\"}");

        var result = service.register(accountId, "alice", "+254 722 000-000");

        assertEquals(DarajaPullRegistrationService.STATUS_REGISTERED, result.status());
        verify(client).register(account, "254722000000");
    }

    @Test
    void responseStatus1001MeansAlreadyRegistered() {
        when(repository.findById(accountId)).thenReturn(Optional.of(account("600000")));
        safaricomResponds("{\"ResponseStatus\":\"1001\",\"ResponseDescription\":\"ShortCode already Registered\"}");

        assertEquals(DarajaPullRegistrationService.STATUS_ALREADY_REGISTERED,
                service.register(accountId, "alice", "0722000000").status());
    }

    @Test
    void aRefusalRecordsWhatSafaricomSaidNotTheCircuitBreakerMessage() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        var refused = org.springframework.web.reactive.function.client.WebClientResponseException.create(
                400, "Bad Request", org.springframework.http.HttpHeaders.EMPTY,
                "{\"errorCode\":\"400.001\",\"errorMessage\":\"Invalid ShortCode\"}".getBytes(), null);
        org.mockito.Mockito.doThrow(new DarajaPullRegistrationService.DarajaRegistrationException(
                "Daraja Pull registration circuit breaker fallback", refused)).when(client).register(any(), any());

        var result = service.register(accountId, "alice", "0722000000");

        assertEquals(DarajaPullRegistrationService.STATUS_FAILED, result.status());
        org.junit.jupiter.api.Assertions.assertTrue(result.detail().contains("HTTP 400")
                && result.detail().contains("Invalid ShortCode"), result.detail());
    }

    @Test
    void theManualAdminPathIsNeverGated() {
        PaymentAccount account = account("600000");
        when(repository.findById(accountId)).thenReturn(Optional.of(account));
        safaricomResponds("{\"ResponseCode\":\"0\"}");

        // Even with the gate off, an operator must be able to register deliberately.
        newService(false).register(accountId, "alice", "0722000000");

        verify(client).register(account, "0722000000");
    }

    // ── a company admin reaches only their own company's account ─────────────

    private PaymentAccount accountOf(String companyCode) {
        PaymentAccount account = account("4328053");
        com.ikonex.ibs_api.domain.company.entity.Company company = new com.ikonex.ibs_api.domain.company.entity.Company();
        company.setCode(companyCode);
        account.setCompany(company);
        when(repository.findById(accountId)).thenReturn(java.util.Optional.of(account));
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        return account;
    }

    @Test
    void ownCompanysAccountIsRegistered() {
        accountOf("CMP-BDK-001");
        safaricomResponds("{\"ResponseCode\":\"0\",\"ResponseDescription\":\"Success\"}");

        var result = service.registerWithinCompany(accountId, "bdkadmin", "cmp-bdk-001", "0722000000");

        assertEquals("4328053", result.shortCode());
        verify(client).register(any(), any());
    }

    @Test
    void anotherCompanysAccountIsNotFoundAndNothingIsSentOrRecorded() {
        accountOf("CMP-ADR-001");

        var other = service.registerWithinCompany(accountId, "bdkadmin", "CMP-BDK-001", "0722000000");
        var missing = service.registerWithinCompany(UUID.randomUUID(), "bdkadmin", "CMP-BDK-001", "0722000000");

        // indistinguishable from an account that does not exist
        assertEquals(DarajaPullRegistrationService.STATUS_FAILED, other.status());
        assertEquals(null, other.shortCode());
        assertEquals(missing.status(), other.status());
        assertEquals(missing.shortCode(), other.shortCode());
        verify(client, never()).register(any(), any());
        verify(repository, never()).save(any());
    }

    @Test
    void sysadminViewingAllCompaniesReachesAnyAccount() {
        accountOf("CMP-ADR-001");
        safaricomResponds("{\"ResponseCode\":\"0\",\"ResponseDescription\":\"Success\"}");

        assertEquals("4328053", service.registerWithinCompany(accountId, "sysadmin", null, "0722000000").shortCode());
    }
}
