package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.ManualVoucherRequest;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.DeviceMacHistoryRepository;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.RouterCredentialService;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.systemsetup.service.NetPackageGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class HotspotVoucherLifecycleTest {

    @Mock HotspotSessionRepository sessionRepository;
    @Mock DeviceMacHistoryRepository macHistoryRepository;
    @Mock NetworkDeviceRepository deviceRepository;
    @Mock RouterCredentialService routerCredentialService;
    @Mock MikrotikClient mikrotikClient;
    @Mock NetPackageRepository netPackageRepository;
    @Mock NetPackageGuard netPackageGuard;
    @Mock MpesaService mpesaService;
    @Mock HotspotRadiusService hotspotRadiusService;
    @Mock TriggerPaymentRepository triggerPaymentRepository;
    @Mock ScopedQueryService scopedQueryService;
    @Mock VoucherIdempotencyService voucherIdempotencyService;

    @InjectMocks HotspotSessionService service;

    private static final String MAC = "78:F2:38:8C:D1:BC";
    private NetworkDevice adrRouter;

    @BeforeEach
    void setUp() {
        adrRouter = device(54L, "ADRINOLD-WESTLANDS", "CMP-ADR-001");
        when(deviceRepository.findByActiveTrueAndCompanyId("CMP-ADR-001")).thenReturn(List.of(adrRouter));
        when(routerCredentialService.decryptWithFallback(any(), any())).thenReturn("pw");
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(any())).thenReturn(Optional.empty());
        when(scopedQueryService.getCurrentUser()).thenReturn(
                UserPrincipal.builder().username("mint-ops").role("SYSADMIN").build());
        when(scopedQueryService.resolveEffectiveCompanyScope(any())).thenReturn("CMP-ADR-001");
        when(netPackageGuard.requireSellable(eq(7L), eq("CMP-ADR-001"), eq(NetPackageGuard.Product.HOTSPOT)))
                .thenReturn(hourPackage());
    }

    @Test
    void mintedVoucherHasNoValidityClockAndNoRadiusRows() {
        NetPackage pkg = hourPackage();
        when(netPackageRepository.findById(7L)).thenReturn(Optional.of(pkg));
        when(deviceRepository.findFirstByActiveTrueAndDeviceTypeIgnoreCaseOrderByIdAsc("MIKROTIK"))
                .thenReturn(Optional.of(adrRouter));

        ManualVoucherRequest request = new ManualVoucherRequest();
        request.setPackageId(7L);
        request.setCount(2);
        request.setPrefix("lo1");
        request.setVoucherType("MIGRATION");
        request.setCodeLength(8);

        List<HotspotSession> minted = service.createManualVouchers(request, (String) null).sessions();

        assertEquals(2, minted.size());
        for (HotspotSession s : minted) {
            assertNull(s.getExpiresAt(), "validity must not start at printing");
            assertNull(s.getStartedAt());
            assertEquals(8, s.getVoucherCode().length());
            assertFalse(s.getVoucherCode().matches(".*[01ILO].*"), "ambiguous characters leaked: " + s.getVoucherCode());
            assertEquals("UNUSED", service.deriveVoucherStateForTest(s));
        }
        verifyNoInteractions(hotspotRadiusService);
    }

    @Test
    void alphabetVoucherIsActivatableAndStartsItsClockAtRedemption() {
        HotspotSession voucher = unredeemedVoucher("KES7HQ2M", "CMP-ADR-001");
        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc("KES7HQ2M")).thenReturn(Optional.of(voucher));
        when(deviceRepository.findByActiveTrueAndDeviceTypeIgnoreCaseAndNameIgnoreCase("MIKROTIK", "ADRINOLD-WESTLANDS"))
                .thenReturn(List.of(adrRouter));

        LocalDateTime before = LocalDateTime.now().minusSeconds(5);
        HotspotSession activated = service.activateVoucher("kes7hq2m", MAC, "10.5.50.20", "ADRINOLD-WESTLANDS");

        assertEquals(MAC, activated.getMacAddress());
        assertSame(adrRouter, activated.getDevice(), "auto-login goes to the serving router, not the minting one");
        assertNotNull(activated.getRedeemedAt());
        assertTrue(activated.getExpiresAt().isAfter(before.plusSeconds(3500)), "1h validity from redemption");
        assertEquals("USED", service.deriveVoucherStateForTest(activated));
        verify(hotspotRadiusService).createHotspotUsersBatch(argThat(list ->
                list.size() == 1 && MAC.equals(list.get(0).macAddress()) && list.get(0).expiryDate() != null));
    }

    @Test
    void voucherFromAnotherCompanyIsRefusedOnThisRouter() {
        HotspotSession voucher = unredeemedVoucher("BDK7HQ2M", "CMP-BDK-001");
        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc("BDK7HQ2M")).thenReturn(Optional.of(voucher));
        when(deviceRepository.findByActiveTrueAndDeviceTypeIgnoreCaseAndNameIgnoreCase("MIKROTIK", "ADRINOLD-WESTLANDS"))
                .thenReturn(List.of(adrRouter));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.activateVoucher("BDK7HQ2M", MAC, "10.5.50.20", "ADRINOLD-WESTLANDS"));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        verifyNoInteractions(hotspotRadiusService);
    }

    @Test
    void reactivationByTheBoundDeviceKeepsTheOriginalExpiry() {
        HotspotSession voucher = unredeemedVoucher("KES7HQ2M", "CMP-ADR-001");
        LocalDateTime expiry = LocalDateTime.now().plusMinutes(20);
        voucher.setMacAddress(MAC);
        voucher.setRedeemedAt(LocalDateTime.now().minusMinutes(40));
        voucher.setStartedAt(LocalDateTime.now().minusMinutes(40));
        voucher.setExpiresAt(expiry);
        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc("KES7HQ2M")).thenReturn(Optional.of(voucher));

        HotspotSession activated = service.activateVoucher("KES7HQ2M", MAC, "10.5.50.20", null);

        assertEquals(expiry, activated.getExpiresAt());
    }

    @Test
    void soldStockCannotBeMintedOnTheNoRevenuePath() {
        ManualVoucherRequest request = new ManualVoucherRequest();
        request.setPackageId(7L);
        request.setCount(1);
        request.setVoucherType("PAID");

        ApiException ex = assertThrows(ApiException.class, () -> service.createManualVouchers(request, (String) null));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void routerMintedVoucherIsLockedToItsRouter() {
        when(netPackageRepository.findById(7L)).thenReturn(Optional.of(hourPackage()));
        when(deviceRepository.findById(54L)).thenReturn(Optional.of(adrRouter));
        adrRouter.setActive(true);

        ManualVoucherRequest request = new ManualVoucherRequest();
        request.setPackageId(7L);
        request.setCount(1);
        request.setVoucherType("MIGRATION");
        request.setDeviceId(54L);
        HotspotSession minted = service.createManualVouchers(request, (String) null).sessions().get(0);

        assertTrue(minted.getDeviceLocked());
        assertSame(adrRouter, minted.getDevice());
        assertEquals("CMP-ADR-001", minted.getCompanyId());

        // Same company, different site: refused.
        NetworkDevice otherSite = device(99L, "ADRINOLD-KILIMANI", "CMP-ADR-001");
        when(deviceRepository.findByActiveTrueAndDeviceTypeIgnoreCaseAndNameIgnoreCase("MIKROTIK", "ADRINOLD-KILIMANI"))
                .thenReturn(List.of(otherSite));
        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(minted.getVoucherCode()))
                .thenReturn(Optional.of(minted));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.activateVoucher(minted.getVoucherCode(), MAC, "10.5.50.20", "ADRINOLD-KILIMANI"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
    }

    @Test
    void compensationRevokesThePurchaseAndLinksTheVoucherToThePayment() {
        java.util.UUID paymentId = java.util.UUID.randomUUID();
        HotspotSession original = unredeemedVoucher("AF726A22", "CMP-ADR-001");
        original.setId(175L);
        original.setMacAddress("4A:AA:9E:1A:5D:1D");
        original.setClientPhone("254790721501");
        com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment payment = settledPayment(paymentId, 175L);
        when(triggerPaymentRepository.findById(paymentId)).thenReturn(Optional.of(payment));
        when(sessionRepository.findById(175L)).thenReturn(Optional.of(original));
        when(sessionRepository.findFirstByPaymentIdAndVoucherType(paymentId, "COMPENSATION")).thenReturn(Optional.empty());
        when(netPackageRepository.findById(7L)).thenReturn(Optional.of(hourPackage()));

        HotspotSession voucher = service.issueCompensationVoucher(paymentId);

        assertEquals("REVOKED", original.getSessionStatus());
        verify(hotspotRadiusService).deleteHotspotUser("AF726A22", "4A:AA:9E:1A:5D:1D", "254790721501");
        assertEquals("COMPENSATION", voucher.getVoucherType());
        assertEquals(paymentId, voucher.getPaymentId());
        assertEquals("CMP-ADR-001", voucher.getCompanyId());
        assertEquals("UIOAC7SJ5A", voucher.getMpesaReference());
        assertNull(voucher.getExpiresAt(), "validity starts at redemption");
        assertEquals("UNUSED", service.deriveVoucherStateForTest(voucher));
    }

    @Test
    void compensationIsIdempotentAndRequiresASettledPayment() {
        java.util.UUID paymentId = java.util.UUID.randomUUID();
        com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment payment = settledPayment(paymentId, null);
        HotspotSession issued = unredeemedVoucher("COMP1234", "CMP-ADR-001");
        when(triggerPaymentRepository.findById(paymentId)).thenReturn(Optional.of(payment));
        when(sessionRepository.findFirstByPaymentIdAndVoucherType(paymentId, "COMPENSATION")).thenReturn(Optional.of(issued));

        assertSame(issued, service.issueCompensationVoucher(paymentId));
        verify(sessionRepository, never()).save(any());

        payment.setIssuccessfull(false);
        payment.setStatus("PENDING_USER_PIN");
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> service.issueCompensationVoucher(paymentId)).getStatus());
    }

    @Test
    void provisioningRetryNeverRevivesACompensatedSession() {
        java.util.UUID paymentId = java.util.UUID.randomUUID();
        HotspotSession revoked = unredeemedVoucher("AF726A22", "CMP-ADR-001");
        revoked.setSessionStatus("REVOKED");
        com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment payment = settledPayment(paymentId, 175L);
        payment.setStatus("PAID_PROVISIONING_FAILED");
        when(triggerPaymentRepository.findById(paymentId)).thenReturn(Optional.of(payment));
        when(sessionRepository.findById(175L)).thenReturn(Optional.of(revoked));

        service.provisionSettledPayment(paymentId);

        assertEquals("REVOKED", revoked.getSessionStatus());
        assertEquals("PAID_PROVISIONING_FAILED", payment.getStatus());
        verifyNoInteractions(hotspotRadiusService);
    }

    private com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment settledPayment(java.util.UUID id, Long sessionId) {
        com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment p = new com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment();
        p.setId(id);
        p.setIssuccessfull(true);
        p.setStatus("COMPLETED");
        p.setPackageId(7);
        p.setSessionId(sessionId);
        p.setRouterId(54L);
        p.setCompanyId("CMP-ADR-001");
        p.setCustomerNumber("254790721501");
        p.setMpesaReceipt("UIOAC7SJ5A");
        p.setAmount(BigDecimal.ONE);
        return p;
    }

    private HotspotSession unredeemedVoucher(String code, String company) {
        HotspotSession s = new HotspotSession();
        s.setVoucherCode(code);
        s.setMacAddress(code);
        s.setClientPhone("MANUAL");
        s.setSessionStatus("ACTIVE");
        s.setSessionTimeout(3600L);
        s.setDurationHours(1);
        s.setStartedAt(null);
        s.setExpiresAt(null);
        s.setCompanyId(company);
        s.setDevice(device(1L, "MINT-DEVICE", company));
        return s;
    }

    private NetworkDevice device(Long id, String name, String company) {
        NetworkDevice d = new NetworkDevice();
        d.setId(id);
        d.setName(name);
        d.setCompanyId(company);
        d.setIpAddress("10.8.1.11");
        d.setPort(8728);
        d.setDeviceType("MIKROTIK");
        return d;
    }

    private NetPackage hourPackage() {
        NetPackage pkg = new NetPackage();
        pkg.setIdxno(7L);
        pkg.setPackageName("1 HOUR");
        pkg.setActiveStatus(true);
        pkg.setPrice(BigDecimal.TEN);
        pkg.setValidityValue(1);
        pkg.setValidityType("hours");
        pkg.setRateLimit("5M/5M");
        return pkg;
    }
}
