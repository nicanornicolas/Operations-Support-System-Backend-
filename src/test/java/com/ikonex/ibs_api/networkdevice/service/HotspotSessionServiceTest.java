package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.controller.HotspotController;
import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.networkdevice.dto.HotspotPaymentRequest;
import com.ikonex.ibs_api.networkdevice.dto.HotspotSessionResponse;
import com.ikonex.ibs_api.networkdevice.dto.HotspotVoucherStatsResponse;
import com.ikonex.ibs_api.networkdevice.dto.ManualVoucherRequest;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.DeviceMacHistoryRepository;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.RouterCredentialService;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class HotspotSessionServiceTest {

    private static final Pattern EIGHT_HEX = Pattern.compile("^[0-9A-F]{8}$");

    @Mock HotspotSessionRepository sessionRepository;
    @Mock DeviceMacHistoryRepository macHistoryRepository;
    @Mock NetworkDeviceRepository deviceRepository;
    @Mock RouterCredentialService routerCredentialService;
    @Mock MikrotikClient mikrotikClient;
    @Mock NetPackageRepository netPackageRepository;
    @Mock MpesaService mpesaService;
    @Mock HotspotRadiusService hotspotRadiusService;
    @Mock TriggerPaymentRepository triggerPaymentRepository;
    @Mock AuditLogService auditLogService;

    HotspotSessionService service;

    @BeforeEach
    void setUp() {
        service = new HotspotSessionService(
                sessionRepository,
                macHistoryRepository,
                deviceRepository,
                routerCredentialService,
                mikrotikClient,
                netPackageRepository,
                mpesaService,
                hotspotRadiusService,
                triggerPaymentRepository
        );
        ReflectionTestUtils.setField(service, "radiusOnlyMode", true);
    }

    @Test
    void voucherGeneratorProducesEightUppercaseHexNoPrefix() {
        for (int i = 0; i < 100; i++) {
            String code = service.generateVoucherCodeForTest();
            assertEquals(8, code.length());
            assertTrue(EIGHT_HEX.matcher(code).matches(), code);
        }
    }

    @Test
    void derivesUnusedForActiveSentinelVoucher() {
        HotspotSession session = voucher("ABCD1234", "ABCD1234", "ACTIVE");
        session.setRedeemedAt(null);
        assertEquals("UNUSED", service.deriveVoucherStateForTest(session));
    }

    @Test
    void derivesUsedForRedeemedRealMacVoucher() {
        HotspotSession session = voucher("ABCD1234", "AA:BB:CC:DD:EE:FF", "ACTIVE");
        session.setRedeemedAt(LocalDateTime.now());
        assertEquals("USED", service.deriveVoucherStateForTest(session));
    }

    @Test
    void derivesExpiredVoidPendingAndFailedStates() {
        assertEquals("EXPIRED", service.deriveVoucherStateForTest(voucher("ABCD1234", "ABCD1234", "EXPIRED")));
        assertEquals("VOID", service.deriveVoucherStateForTest(voucher("ABCD1234", "ABCD1234", "DISCONNECTED")));
        assertEquals("VOID", service.deriveVoucherStateForTest(voucher("ABCD1234", "ABCD1234", "REVOKED")));
        assertEquals("PENDING", service.deriveVoucherStateForTest(voucher("ABCD1234", "ABCD1234", "PENDING")));
        assertEquals("FAILED", service.deriveVoucherStateForTest(voucher("ABCD1234", "ABCD1234", "FAILED")));
    }

    @Test
    void createManualVouchersSharesBatchUsesEightHexCodesAndRequestedVoucherType() {
        NetPackage pkg = packageEntity();
        NetworkDevice device = device();
        ManualVoucherRequest request = new ManualVoucherRequest();
        request.setPackageId(10L);
        request.setCount(5);
        request.setVoucherType("DEMO");

        when(netPackageRepository.findById(10L)).thenReturn(Optional.of(pkg));
        when(deviceRepository.findFirstByActiveTrueAndDeviceTypeIgnoreCaseOrderByIdAsc("MIKROTIK"))
                .thenReturn(Optional.of(device));
        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(anyString())).thenReturn(Optional.empty());
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(invocation -> invocation.getArgument(0));

        List<HotspotSession> created = service.createManualVouchers(request);

        assertEquals(5, created.size());
        String batch = created.get(0).getVoucherBatchId();
        assertNotNull(batch);
        assertTrue(batch.startsWith("VBH-"));
        created.forEach(session -> {
            assertEquals(batch, session.getVoucherBatchId());
            assertEquals("DEMO", session.getVoucherType());
            assertEquals(pkg.getPrice(), session.getAmountPaid());
            assertTrue(EIGHT_HEX.matcher(session.getVoucherCode()).matches(), session.getVoucherCode());
            assertEquals(session.getVoucherCode(), session.getMacAddress());
        });
        verify(hotspotRadiusService, times(5)).createHotspotUsersBatch(anyList());
    }

    @Test
    void activateUnusedVoucherBindsMacStampsRedeemedAndReturnsUsed() {
        HotspotSession session = voucher("ABCD1234", "ABCD1234", "ACTIVE");
        session.setDevice(device());
        session.setExpiresAt(LocalDateTime.now().plusHours(1));

        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc("ABCD1234"))
                .thenReturn(Optional.of(session));
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(invocation -> invocation.getArgument(0));

        HotspotSession activated = service.activateVoucher("abcd1234", "AA:BB:CC:DD:EE:FF", "10.5.50.9");

        assertEquals("AA:BB:CC:DD:EE:FF", activated.getMacAddress());
        assertNotNull(activated.getRedeemedAt());
        assertEquals("USED", service.toSessionResponse(activated).getVoucherState());
        verify(hotspotRadiusService).createHotspotUsersBatch(anyList());
    }

    @Test
    void activateAlreadyBoundVoucherFromDifferentMacThrowsConflict() {
        HotspotSession session = voucher("ABCD1234", "AA:BB:CC:DD:EE:FF", "ACTIVE");
        session.setDevice(device());
        session.setExpiresAt(LocalDateTime.now().plusHours(1));
        session.setRedeemedAt(LocalDateTime.now());

        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc("ABCD1234"))
                .thenReturn(Optional.of(session));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.activateVoucher("ABCD1234", "11:22:33:44:55:66", "10.5.50.9"));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void publicVoucherStatusIsCaseInsensitiveAndReturns404ForBogusCode() {
        HotspotSession session = voucher("ABCD1234", "ABCD1234", "ACTIVE");
        when(sessionRepository.findFirstByVoucherCodeIgnoreCaseOrderByCreatedAtDesc("ABCD1234"))
                .thenReturn(Optional.of(session));

        HotspotController controller = new HotspotController(service, null, auditLogService, null);
        ResponseEntity<?> response = controller.getVoucherStatus("abcd1234");
        assertEquals(200, response.getStatusCode().value());

        ApiException ex = assertThrows(ApiException.class, () -> service.getVoucherStatus("bogus999"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void getVoucherStatsReturnsCountsAndRoundedRedemptionRate() {
        when(sessionRepository.count(any(Specification.class))).thenReturn(5L, 2L, 3L);
        when(sessionRepository.countDistinctVoucherBatchIds(null, null)).thenReturn(1L);

        HotspotVoucherStatsResponse stats = service.getVoucherStats(null, null);

        assertEquals(5, stats.getTotalVoucherCodes());
        assertEquals(2, stats.getUsedCodes());
        assertEquals(3, stats.getUnusedCodes());
        assertEquals(1, stats.getBatches());
        assertEquals(40, stats.getRedemptionRatePercent());
    }

    @Test
    void paidCallbackActivationUsesPaymentLinkedSessionInsteadOfNewestPhonePending() {
        UUID paymentId = UUID.randomUUID();
        HotspotSession linked = voucher("PREPAID1", "AA:BB:CC:DD:EE:01", "PENDING");
        linked.setId(11L);
        linked.setSessionTimeout(1800L);
        linked.setDevice(device());
        TriggerPayment payment = TriggerPayment.builder()
                .id(paymentId)
                .sessionId(11L)
                .build();

        when(triggerPaymentRepository.findById(paymentId)).thenReturn(Optional.of(payment));
        when(sessionRepository.findById(11L)).thenReturn(Optional.of(linked));
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Optional<HotspotSession> activated = service.activateSession(
                "254700000000", "MPESA123", BigDecimal.ONE, paymentId);

        assertTrue(activated.isPresent());
        assertEquals(11L, activated.get().getId());
        assertEquals("PREPAID1", activated.get().getVoucherCode());
        assertEquals(1800L, activated.get().getSessionTimeout());
        verify(sessionRepository, never()).findPendingByPayerPhone(anyString());
    }

    @Test
    void radiusAccountingResolvesMacUsernameAndDisconnectsSession() {
        HotspotSession session = voucher("ABCD1234", "AA:BB:CC:DD:EE:FF", "ACTIVE");
        when(sessionRepository.findSessionsByAccountingIdentifier("AA:BB:CC:DD:EE:FF", "AA:BB:CC:DD:EE:FF"))
                .thenReturn(List.of(session));

        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername("aa-bb-cc-dd-ee-ff");
        request.setAcctStatusType("Stop");
        request.setAcctInputOctets(10L);
        request.setAcctOutputOctets(20L);

        service.handleRadiusAccounting(request);

        assertEquals("DISCONNECTED", session.getSessionStatus());
        assertEquals(10L, session.getDataUploadedBytes());
        assertEquals(20L, session.getDataDownloadedBytes());
        assertNotNull(session.getEndedAt());
        verify(sessionRepository).save(session);
    }

    @Test
    void minutePackageKeepsExactSessionTimeout() {
        NetPackage pkg = packageEntity();
        pkg.setValidityType("minutes");
        pkg.setValidityValue(30);
        NetworkDevice device = device();
        ManualVoucherRequest request = new ManualVoucherRequest();
        request.setPackageId(10L);
        request.setCount(1);

        when(netPackageRepository.findById(10L)).thenReturn(Optional.of(pkg));
        when(deviceRepository.findFirstByActiveTrueAndDeviceTypeIgnoreCaseOrderByIdAsc("MIKROTIK"))
                .thenReturn(Optional.of(device));
        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(anyString())).thenReturn(Optional.empty());
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(invocation -> invocation.getArgument(0));

        HotspotSession created = service.createManualVouchers(request).get(0);

        assertEquals(1800L, created.getSessionTimeout());
        assertEquals(1, created.getDurationHours());
        assertEquals(30, java.time.Duration.between(created.getStartedAt(), created.getExpiresAt()).toMinutes());
    }

    // ── Company-resolution regression tests (HotspotPaymentRequest.companyId) ──────

    /**
     * Captive portal URL params were stripped by iOS/Android CNA → IP subnet
     * lookup yields nothing, the single-device fallback returns the only router
     * on the system, and that router (legacy row) has NULL company_id.  The
     * package also has NULL company_id (unscoped legacy package).  The ONLY
     * working source is request.companyId.  Regression for the real
     * user-reported bug.
     *
     * TEMPORARILY DISABLED (2026-09-24): HotspotPaymentRequest.companyId field
     * and the 4-level company resolution chain were reverted out of production
     * because the captive portal frontend does not yet send the field.
     * Re-enable after the coordinated frontend+backend rollout.
     */
    @Test
    @Disabled("Rolled back: HotspotPaymentRequest.companyId + resolution chain reverted in prod; re-enable after frontend+backend rollout")
    void prepareHotspotPayment_usesRequestCompanyId_whenDeviceAndPackageAreUnscoped() {
        NetPackage pkg = packageEntity();
        pkg.setCompanyId(null);  // legacy unscoped package
        NetworkDevice unscopedDevice = device();
        unscopedDevice.setCompanyId(null);  // ← legacy router row, never tenancy-stamped
        HotspotPaymentRequest req = new HotspotPaymentRequest();
        req.setPackageId(10L);
        req.setPhone("0700000000");
        req.setMacAddress("AA:BB:CC:DD:EE:FF");
        req.setClientIp("10.99.99.42");  // subnet prefix won't match → single-device fallback used
        req.setCompanyId("CMP-BDK-001"); // ← the captive portal declares its tenant

        when(netPackageRepository.findById(10L)).thenReturn(Optional.of(pkg));
        when(deviceRepository.findActiveMikrotikCandidatesByIpPrefix(anyString()))
                .thenReturn(List.of());  // IP match miss → fall through to single-device lookup
        when(deviceRepository.findFirstByActiveTrueAndDeviceTypeIgnoreCaseOrderByIdAsc("MIKROTIK"))
                .thenReturn(Optional.of(unscopedDevice));
        when(sessionRepository.countActiveSessionsForPhoneExcludingMac(anyString(), anyString(), any()))
                .thenReturn(0L);
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(triggerPaymentRepository.save(any(TriggerPayment.class)))
                .thenAnswer(inv -> { TriggerPayment tp = inv.getArgument(0); tp.setId(UUID.randomUUID()); return tp; });

        HotspotSessionService.PreparedHotspotPayment prep = service.prepareHotspotPayment(req);

        assertEquals("CMP-BDK-001", prep.companyId());

        org.mockito.ArgumentCaptor<HotspotSession> sessionCaptor =
                org.mockito.ArgumentCaptor.forClass(HotspotSession.class);
        verify(sessionRepository).save(sessionCaptor.capture());
        assertEquals("CMP-BDK-001", sessionCaptor.getValue().getCompanyId());

        org.mockito.ArgumentCaptor<TriggerPayment> tpCaptor =
                org.mockito.ArgumentCaptor.forClass(TriggerPayment.class);
        verify(triggerPaymentRepository).save(tpCaptor.capture());
        assertEquals("CMP-BDK-001", tpCaptor.getValue().getCompanyId());
    }

    /**
     * Device.company_id is canonical.  If the captive portal request agrees,
     * resolution passes cleanly and no mismatch guard fires.
     *
     * TEMPORARILY DISABLED (2026-09-24): see sibling test disable reason above.
     */
    @Test
    @Disabled("Rolled back: HotspotPaymentRequest.companyId + resolution chain reverted in prod; re-enable after frontend+backend rollout")
    void prepareHotspotPayment_deviceCompanyIsCanonicalOverRequest() {
        NetPackage pkg = packageEntity();
        pkg.setCompanyId(null);
        NetworkDevice dev = device();  // companyId = "CO-1"
        HotspotPaymentRequest req = new HotspotPaymentRequest();
        req.setPackageId(10L);
        req.setPhone("0700000000");
        req.setMacAddress("AA:BB:CC:DD:EE:FF");
        req.setClientIp("10.5.50.9");
        req.setCompanyId("CO-1");  // agrees with device → clean pass

        when(netPackageRepository.findById(10L)).thenReturn(Optional.of(pkg));
        when(deviceRepository.findActiveMikrotikCandidatesByIpPrefix(anyString()))
                .thenReturn(List.of(dev));
        when(sessionRepository.countActiveSessionsForPhoneExcludingMac(anyString(), anyString(), any()))
                .thenReturn(0L);
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(triggerPaymentRepository.save(any(TriggerPayment.class)))
                .thenAnswer(inv -> { TriggerPayment tp = inv.getArgument(0); tp.setId(UUID.randomUUID()); return tp; });

        HotspotSessionService.PreparedHotspotPayment prep = service.prepareHotspotPayment(req);

        assertEquals("CO-1", prep.companyId());
    }

    /**
     * Track-2 (P2) guard: if the captive portal declares one tenant but the
     * phone is actually connected to a router owned by a DIFFERENT tenant we
     * reject hard.  Never silently coerce — that posts money into the wrong
     * paybill.
     *
     * TEMPORARILY DISABLED (2026-09-24): see sibling test disable reason above.
     */
    @Test
    @Disabled("Rolled back: HotspotPaymentRequest.companyId + resolution chain reverted in prod; re-enable after frontend+backend rollout")
    void prepareHotspotPayment_rejectsCrossTenantMismatch() {
        NetPackage pkg = packageEntity();
        pkg.setCompanyId(null);
        NetworkDevice dev = device();  // companyId = "CO-1"
        HotspotPaymentRequest req = new HotspotPaymentRequest();
        req.setPackageId(10L);
        req.setPhone("0700000000");
        req.setMacAddress("AA:BB:CC:DD:EE:FF");
        req.setClientIp("10.5.50.9");
        req.setCompanyId("CO-OTHER");  // ← DIFFERS from device → cross-tenant risk

        when(netPackageRepository.findById(10L)).thenReturn(Optional.of(pkg));
        when(deviceRepository.findActiveMikrotikCandidatesByIpPrefix(anyString()))
                .thenReturn(List.of(dev));

        ApiException ex = assertThrows(ApiException.class, () -> service.prepareHotspotPayment(req));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertTrue(ex.getMessage().contains("CO-OTHER"),
                "must name the requested company in the error, got: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("CO-1"),
                "must name the device company in the error, got: " + ex.getMessage());
    }

    /**
     * All four resolution sources are effectively null → fail closed with
     * SERVICE_UNAVAILABLE + actionable diagnostic text that tells the admin
     * exactly what to fix.  No more guessing from "not configured".
     *
     * Fixture mirrors the real production state:
     *   • legacy router row exists but has NULL company_id
     *   • legacy package row exists but has NULL company_id
     *   • public endpoint → no JWT principal
     *   • captive portal frontend → forgot to send request.companyId
     *
     * TEMPORARILY DISABLED (2026-09-24): see sibling test disable reason above.
     */
    @Test
    @Disabled("Rolled back: HotspotPaymentRequest.companyId + resolution chain reverted in prod; re-enable after frontend+backend rollout")
    void prepareHotspotPayment_failsClosedWithDiagnostics_whenAllSourcesNull() {
        NetPackage pkg = packageEntity();
        pkg.setCompanyId(null);  // legacy unscoped
        NetworkDevice unscopedDevice = device();
        unscopedDevice.setCompanyId(null);  // legacy router row, never tenancy-stamped
        HotspotPaymentRequest req = new HotspotPaymentRequest();
        req.setPackageId(10L);
        req.setPhone("0700000000");
        req.setMacAddress("AA:BB:CC:DD:EE:FF");
        req.setClientIp("10.99.99.42");
        // ← request.companyId deliberately NOT SET.  This is the reported bug.

        when(netPackageRepository.findById(10L)).thenReturn(Optional.of(pkg));
        when(deviceRepository.findActiveMikrotikCandidatesByIpPrefix(anyString()))
                .thenReturn(List.of());
        when(deviceRepository.findFirstByActiveTrueAndDeviceTypeIgnoreCaseOrderByIdAsc("MIKROTIK"))
                .thenReturn(Optional.of(unscopedDevice));
        when(sessionRepository.countActiveSessionsForPhoneExcludingMac(anyString(), anyString(), any()))
                .thenReturn(0L);

        ApiException ex = assertThrows(ApiException.class, () -> service.prepareHotspotPayment(req));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        // Actionable fix hint for the operator.
        assertTrue(ex.getMessage().contains("companyId"),
                "error must tell operator that captive portal must send request.companyId, got: " + ex.getMessage());
        // Structured diagnostic snapshot — grep + log aggregators pick this up.
        assertTrue(ex.getMessage().contains("sources=") || ex.getMessage().contains("Diagnostic"),
                "error must contain resolution-source diagnostic snapshot, got: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("package_id=10"),
                "diagnostic snapshot must name package_id for log filtering, got: " + ex.getMessage());
    }

    private HotspotSession voucher(String code, String mac, String status) {
        HotspotSession session = new HotspotSession();
        session.setId(1L);
        session.setVoucherCode(code);
        session.setMacAddress(mac);
        session.setClientPhone("254700000000");
        session.setPayerPhone("254700000000");
        session.setPackageName("Test Package");
        session.setBandwidthProfile("10M/10M");
        session.setDurationHours(24);
        session.setAmountPaid(BigDecimal.valueOf(900));
        session.setSessionStatus(status);
        session.setStartedAt(LocalDateTime.now().minusMinutes(5));
        session.setExpiresAt(LocalDateTime.now().plusHours(1));
        session.setVoucherType("PAID");
        return session;
    }

    private NetPackage packageEntity() {
        return NetPackage.builder()
                .idxno(10L)
                .packageName("10M Daily")
                .price(BigDecimal.valueOf(900))
                .activeStatus(true)
                .validityType("days")
                .validityValue(30)
                .speedUpload(10)
                .speedDownload(10)
                .bandwidthType("mbps")
                .maxDevices(1)
                .build();
    }

    private NetworkDevice device() {
        NetworkDevice device = new NetworkDevice();
        device.setId(1L);
        device.setName("Router 1");
        device.setIpAddress("10.5.50.1");
        device.setPort(8728);
        device.setUsername("admin");
        device.setPassword("cipher");
        device.setDeviceType("MIKROTIK");
        device.setStationId("ST-1");
        device.setCompanyId("CO-1");
        return device;
    }
}
