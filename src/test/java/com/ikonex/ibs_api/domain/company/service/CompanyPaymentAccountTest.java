package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountRequest;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountResponse;
import com.ikonex.ibs_api.domain.company.dto.PaymentAccountUpdateRequest;
import com.ikonex.ibs_api.domain.company.dto.PaymentReadinessResponse;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.service.DarajaPullRegistrationService;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.paymentintegration.service.PaymentAccountReadinessService;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Onboarding a company's mobile-money account through the API alone: what a future company
 * needs, with no environment variable and no code change.
 */
class CompanyPaymentAccountTest {

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final PaymentAccountRepository accounts = mock(PaymentAccountRepository.class);
    private final EncryptionUtil encryption = mock(EncryptionUtil.class);
    private final PaymentShortCodeDirectory shortCodes = mock(PaymentShortCodeDirectory.class);
    private PaymentAccountReadinessService readiness;
    private CompanyService service;
    private Company newIsp;

    @BeforeEach
    void setUp() {
        when(encryption.encrypt(anyString())).thenAnswer(call -> "enc:" + call.getArgument(0));
        when(encryption.decrypt(anyString())).thenAnswer(call -> {
            String stored = call.getArgument(0);
            if (!stored.startsWith("enc:")) {
                throw new RuntimeException("Error decrypting value");
            }
            return stored.substring(4);
        });
        when(accounts.save(any(PaymentAccount.class))).thenAnswer(call -> {
            PaymentAccount saved = call.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(UUID.randomUUID());
            }
            return saved;
        });
        when(accounts.saveAndFlush(any(PaymentAccount.class))).thenAnswer(call -> call.getArgument(0));
        readiness = new PaymentAccountReadinessService(companies, accounts, encryption);
        service = new CompanyService(companies, accounts, encryption, mock(AuditLogService.class),
                mock(ScopedQueryService.class), mock(MpesaService.class), mock(DarajaPullRegistrationService.class),
                readiness, mock(ApplicationEventPublisher.class), shortCodes);
        newIsp = Company.builder().id(UUID.randomUUID()).code("CMP-NEW-001").name("New ISP").alias("NEW").isActive(true).build();
        when(companies.findByCode("CMP-NEW-001")).thenReturn(Optional.of(newIsp));
    }

    private static PaymentAccountRequest paybill(String shortCode) {
        PaymentAccountRequest request = new PaymentAccountRequest();
        request.setAccountType(PaymentAccountType.PAYBILL);
        request.setShortCode(shortCode);
        request.setClientKey("key");
        request.setClientSecret("secret");
        request.setPasskey("passkey");
        return request;
    }

    private PaymentAccount existing(Company owner, String shortCode, boolean isDefault) {
        PaymentAccount account = PaymentAccount.builder().id(UUID.randomUUID()).company(owner).provider("MPESA")
                .accountType(PaymentAccountType.PAYBILL).shortCode(shortCode).encryptedConsumerKey("enc:k")
                .encryptedConsumerSecret("enc:s").encryptedPasskey("enc:p").isDefault(isDefault).isActive(true).build();
        when(accounts.findByIdAndCompany_Id(account.getId(), owner.getId())).thenReturn(Optional.of(account));
        return account;
    }

    @Test
    void aNewCompanysFirstAccountIsStoredCompleteAndBecomesItsDefault() {
        PaymentAccountResponse created = service.createPaymentAccount("CMP-NEW-001", paybill(" 500600 "));

        assertEquals("500600", created.getShortCode());
        assertTrue(created.getIsDefault());              // not asked for, but it is the only one
        assertTrue(created.getCredentialsComplete());    // key, secret AND passkey were stored
        assertEquals("MPESA", created.getProvider());
    }

    @Test
    void anAccountThatCouldNeverCollectIsRefused() {
        PaymentAccountRequest noPasskey = paybill("500600");
        noPasskey.setPasskey(null);
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> service.createPaymentAccount("CMP-NEW-001", noPasskey)).getStatus());

        PaymentAccountRequest airtel = paybill("500600");
        airtel.setProvider("airtel");
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> service.createPaymentAccount("CMP-NEW-001", airtel)).getStatus());
        verify(accounts, never()).saveAndFlush(any(PaymentAccount.class));
    }

    @org.junit.jupiter.api.AfterEach
    void signOut() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    private static void signIn(String role) {
        var user = com.ikonex.ibs_api.security.jwt.UserPrincipal.builder().username("tester").role(role).build();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    private static PaymentShortCodeDirectory.Use use(String code, String name, String type, boolean shared,
                                                     String key, String secret, String passkey) {
        UUID id = UUID.randomUUID();
        return new PaymentShortCodeDirectory.Use(UUID.randomUUID(), id, id, code, name, type, shared, true,
                key, secret, passkey);
    }

    private static PaymentAccountRequest sharedPaybillWithoutCredentials(String shortCode) {
        PaymentAccountRequest request = paybill(shortCode);
        request.setClientKey(null);
        request.setClientSecret(null);
        request.setPasskey(null);
        request.setShared(true);
        return request;
    }

    @Test
    void aShortCodeOfAnotherCompanyCannotBeAdded() {
        when(shortCodes.activeUses("MPESA", "4328053"))
                .thenReturn(List.of(use("CMP-BDK-001", "Bedak", "PAYBILL", false, "enc:k", "enc:s", "enc:p")));

        ApiException refused = assertThrows(ApiException.class,
                () -> service.createPaymentAccount("CMP-NEW-001", paybill("4328053")));
        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        assertFalse(refused.getMessage().contains("CMP-BDK"));   // does not say whose it is
        verify(accounts, never()).saveAndFlush(any(PaymentAccount.class));
    }

    @Test
    void makingASecondAccountTheDefaultDemotesTheFirstInTheSameChange() {
        PaymentAccount first = existing(newIsp, "500600", true);
        when(accounts.findByCompany_IdAndIsActiveTrue(newIsp.getId())).thenReturn(List.of(first));
        when(accounts.findByCompany_IdAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(newIsp.getId(), PaymentAccountType.PAYBILL))
                .thenReturn(Optional.of(first));

        PaymentAccountRequest second = paybill("500700");
        assertFalse(service.createPaymentAccount("CMP-NEW-001", second).getIsDefault());   // not asked: stays secondary
        assertTrue(first.getIsDefault());

        second.setShortCode("500800");
        second.setIsDefault(true);
        assertTrue(service.createPaymentAccount("CMP-NEW-001", second).getIsDefault());
        assertFalse(first.getIsDefault());
    }

    @Test
    void credentialsAreReplacedOneAtATime() {
        PaymentAccount account = existing(newIsp, "500600", true);
        PaymentAccountUpdateRequest change = new PaymentAccountUpdateRequest();
        change.setPasskey("new-passkey");

        service.updatePaymentAccount("CMP-NEW-001", account.getId(), change);

        assertEquals("enc:new-passkey", account.getEncryptedPasskey());
        assertEquals("enc:k", account.getEncryptedConsumerKey());      // untouched
        assertTrue(account.getIsDefault() && account.getIsActive());
    }

    @Test
    void anActiveCompanysOnlyDefaultAccountCannotBeSwitchedOffOrDemoted() {
        PaymentAccount account = existing(newIsp, "500600", true);
        PaymentAccountUpdateRequest off = new PaymentAccountUpdateRequest();
        off.setIsActive(false);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
                () -> service.updatePaymentAccount("CMP-NEW-001", account.getId(), off)).getStatus());
        PaymentAccountUpdateRequest demote = new PaymentAccountUpdateRequest();
        demote.setIsDefault(false);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
                () -> service.updatePaymentAccount("CMP-NEW-001", account.getId(), demote)).getStatus());
        assertTrue(account.getIsActive() && account.getIsDefault());
    }

    @Test
    void anAccountOfAnotherCompanyIsNotFound() {
        PaymentAccountUpdateRequest change = new PaymentAccountUpdateRequest();
        change.setPasskey("x");
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
                () -> service.updatePaymentAccount("CMP-NEW-001", UUID.randomUUID(), change)).getStatus());
    }

    @Test
    void readinessNamesWhatIsMissingForAnyCompany() {
        PaymentReadinessResponse none = readiness.check(newIsp);
        assertFalse(none.ready());
        assertEquals("No default active PAYBILL or TILL payment account", none.problem());

        PaymentAccount account = existing(newIsp, "500600", true);
        when(accounts.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue("CMP-NEW-001", PaymentAccountType.PAYBILL))
                .thenReturn(Optional.of(account));
        assertTrue(readiness.check(newIsp).ready());

        account.setEncryptedPasskey(null);
        assertEquals("The passkey is missing or cannot be read", readiness.check(newIsp).problem());
        account.setEncryptedPasskey("garbled");           // stored with another encryption key
        assertEquals("The passkey is missing or cannot be read", readiness.check(newIsp).problem());
    }

    // ── shared paybills ──────────────────────────────────────────────────────

    @Test
    void anAdministratorIsToldWhoseItIsAndHowToShareIt() {
        signIn("SYSADMIN");
        when(shortCodes.activeUses("MPESA", "1279645"))
                .thenReturn(List.of(use("CMP-BST-003", "Beesmart C", "PAYBILL", false, "enc:k", "enc:s", "enc:p")));

        ApiException refused = assertThrows(ApiException.class,
                () -> service.createPaymentAccount("CMP-NEW-001", paybill("1279645")));

        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        assertTrue(refused.getMessage().contains("Beesmart C (CMP-BST-003)"), refused.getMessage());
        assertTrue(refused.getMessage().contains("shared"), refused.getMessage());
    }

    @Test
    void aSharedPaybillTakesTheSavedCredentialsAndMarksTheOtherAccountsShared() {
        signIn("SYSADMIN");
        var beesmartC = use("CMP-BST-003", "Beesmart C", "PAYBILL", false, "enc:k3", "enc:s3", "enc:p3");
        when(shortCodes.activeUses("MPESA", "1279645")).thenReturn(List.of(beesmartC));

        PaymentAccountResponse created = service.createPaymentAccount("CMP-NEW-001",
                sharedPaybillWithoutCredentials("1279645"));

        assertTrue(created.getShared());
        assertTrue(created.getCredentialsComplete());
        verify(shortCodes).markShared(beesmartC);
        var saved = org.mockito.ArgumentCaptor.forClass(PaymentAccount.class);
        verify(accounts).saveAndFlush(saved.capture());
        assertEquals("enc:k3", saved.getValue().getEncryptedConsumerKey());
        assertEquals("enc:p3", saved.getValue().getEncryptedPasskey());
    }

    @Test
    void credentialsTypedInForASharedPaybillAreKept() {
        signIn("SYSADMIN");
        when(shortCodes.activeUses("MPESA", "1279645"))
                .thenReturn(List.of(use("CMP-BST-003", "Beesmart C", "PAYBILL", true, "enc:k3", "enc:s3", "enc:p3")));
        PaymentAccountRequest own = paybill("1279645");
        own.setShared(true);

        service.createPaymentAccount("CMP-NEW-001", own);

        var saved = org.mockito.ArgumentCaptor.forClass(PaymentAccount.class);
        verify(accounts).saveAndFlush(saved.capture());
        assertEquals("enc:key", saved.getValue().getEncryptedConsumerKey());
        verify(shortCodes, never()).markShared(any());          // already shared
    }

    @Test
    void withNoSavedCredentialsToTakeTheyMustBeTypedIn() {
        signIn("SYSADMIN");
        when(shortCodes.activeUses("MPESA", "1279645"))
                .thenReturn(List.of(use("CMP-BST-003", "Beesmart C", "PAYBILL", true, "enc:k3", null, "enc:p3")));

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () -> service.createPaymentAccount(
                "CMP-NEW-001", sharedPaybillWithoutCredentials("1279645"))).getStatus());
        verify(accounts, never()).saveAndFlush(any(PaymentAccount.class));
    }

    @Test
    void onlyAnAdministratorMayShare() {
        signIn("01");
        when(shortCodes.activeUses("MPESA", "1279645"))
                .thenReturn(List.of(use("CMP-BST-003", "Beesmart C", "PAYBILL", true, "enc:k", "enc:s", "enc:p")));

        ApiException refused = assertThrows(ApiException.class, () -> service.createPaymentAccount(
                "CMP-NEW-001", sharedPaybillWithoutCredentials("1279645")));
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
        verify(shortCodes, never()).markShared(any());
    }

    @Test
    void aTillCannotJoinASharedPaybill() {
        signIn("SYSADMIN");
        when(shortCodes.activeUses("MPESA", "1279645"))
                .thenReturn(List.of(use("CMP-BST-003", "Beesmart C", "PAYBILL", true, "enc:k", "enc:s", "enc:p")));
        PaymentAccountRequest till = paybill("1279645");
        till.setAccountType(PaymentAccountType.TILL);
        till.setTillNumber("888");
        till.setShared(true);

        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
                () -> service.createPaymentAccount("CMP-NEW-001", till)).getStatus());
    }

    @Test
    void theSameCompanyCannotHoldTheSameShortCodeTwiceEvenShared() {
        signIn("SYSADMIN");
        var own = new PaymentShortCodeDirectory.Use(UUID.randomUUID(), newIsp.getId(), newIsp.getId(), "CMP-NEW-001",
                "New ISP", "PAYBILL", true, true, "enc:k", "enc:s", "enc:p");
        when(shortCodes.activeUses("MPESA", "1279645")).thenReturn(List.of(own));

        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> service.createPaymentAccount(
                "CMP-NEW-001", sharedPaybillWithoutCredentials("1279645"))).getStatus());
    }

    @Test
    void aRefusalByTheDatabaseIsAReadableConflictNotAnInternalError() {
        signIn("SYSADMIN");
        when(shortCodes.activeUses("MPESA", "1279645")).thenReturn(List.of());   // someone else was faster
        when(accounts.saveAndFlush(any(PaymentAccount.class))).thenThrow(
                new org.springframework.dao.DataIntegrityViolationException("could not execute statement",
                        new RuntimeException("ERROR: Short code 1279645 is already in use by company CMP-BST-003 "
                                + "and is not marked shared on both accounts\n  Where: PL/pgSQL function")));

        ApiException refused = assertThrows(ApiException.class,
                () -> service.createPaymentAccount("CMP-NEW-001", paybill("1279645")));
        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        assertEquals("Short code 1279645 is already in use by company CMP-BST-003 and is not marked shared on both "
                + "accounts", refused.getMessage());

        signIn("01");
        ApiException toStaff = assertThrows(ApiException.class,
                () -> service.createPaymentAccount("CMP-NEW-001", paybill("1279645")));
        assertFalse(toStaff.getMessage().contains("CMP-BST"), toStaff.getMessage());
    }

    @Test
    void aPaybillCannotBeUnsharedWhileAnotherCompanyStillUsesIt() {
        signIn("SYSADMIN");
        PaymentAccount account = existing(newIsp, "1279645", true);
        account.setShared(true);
        when(shortCodes.activeUses("MPESA", "1279645")).thenReturn(List.of(
                new PaymentShortCodeDirectory.Use(account.getId(), newIsp.getId(), newIsp.getId(), "CMP-NEW-001",
                        "New ISP", "PAYBILL", true, true, "enc:k", "enc:s", "enc:p"),
                use("CMP-BST-003", "Beesmart C", "PAYBILL", true, "enc:k", "enc:s", "enc:p")));
        PaymentAccountUpdateRequest unshare = new PaymentAccountUpdateRequest();
        unshare.setShared(false);

        ApiException refused = assertThrows(ApiException.class,
                () -> service.updatePaymentAccount("CMP-NEW-001", account.getId(), unshare));
        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        assertTrue(refused.getMessage().contains("Beesmart C"));
        assertTrue(account.getShared());

        signIn("01");
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                () -> service.updatePaymentAccount("CMP-NEW-001", account.getId(), unshare)).getStatus());
    }
}
