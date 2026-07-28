package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.dto.ManualVoucherRequest;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.DeviceMacHistoryRepository;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HotspotSessionServiceTest {

    @Mock private HotspotSessionRepository sessionRepository;
    @Mock private DeviceMacHistoryRepository macHistoryRepository;
    @Mock private NetworkDeviceRepository deviceRepository;
    @Mock private AesEncryptionUtil aesEncryptionUtil;
    @Mock private MikrotikClient mikrotikClient;
    @Mock private NetPackageRepository netPackageRepository;
    @Mock private MpesaService mpesaService;
    @Mock private HotspotRadiusService hotspotRadiusService;
    @Mock private TriggerPaymentRepository triggerPaymentRepository;

    @InjectMocks
    private HotspotSessionService hotspotSessionService;

    @Test
    void activateSessionDerivesVoucherConcurrentUserLimitFromPackageCapacity() {
        NetworkDevice device = new NetworkDevice();
        device.setName("Core Router");

        HotspotSession session = new HotspotSession();
        session.setId(10L);
        session.setDevice(device);
        session.setPackageId(1L);
        session.setMacAddress("AA:BB:CC:DD:EE:01");
        session.setPayerPhone("0712345678");
        session.setClientPhone("0712345678");
        session.setBandwidthProfile("2M/5M");
        session.setDurationHours(1);
        session.setSessionStatus("PENDING");
        session.setStartedAt(LocalDateTime.now());

        NetPackage hotspotPackage = NetPackage.builder()
                .idxno(1L)
                .maxDevices(5)
                .build();

        when(sessionRepository.findPendingByPayerPhone("0712345678")).thenReturn(List.of(session));
        when(netPackageRepository.findById(1L)).thenReturn(Optional.of(hotspotPackage));
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(invocation -> invocation.getArgument(0));

        HotspotSession activated = hotspotSessionService.activateSession(
                "0712345678",
                "MPESA123",
                BigDecimal.TEN)
                .orElseThrow(() -> new AssertionError("Expected session to be activated"));

        assertEquals(5, activated.getConcurrentUserLimit());
        verify(hotspotRadiusService).createHotspotUser(
                eq(activated.getVoucherCode()),
                eq("2M/5M"),
                eq(activated.getExpiresAt()),
                eq(5));
    }

    @Test
    void createManualVouchersCreatesRadiusUsersForEachVoucher() {
        ManualVoucherRequest request = new ManualVoucherRequest();
        request.setPackageId(1L);
        request.setCount(2);
        request.setStationId("ST-001");
        request.setCompanyId("CO-001");

        NetworkDevice device = new NetworkDevice();
        device.setName("Station Router");
        device.setDeviceType("MIKROTIK");
        device.setStationId("ST-001");
        device.setCompanyId("CO-001");

        NetPackage hotspotPackage = NetPackage.builder()
                .idxno(1L)
                .packageName("One Hour")
                .price(BigDecimal.TEN)
                .activeStatus(true)
                .validityType("hours")
                .validityValue(1)
                .rateLimit("2M/5M")
                .maxDevices(3)
                .build();

        when(netPackageRepository.findById(1L)).thenReturn(Optional.of(hotspotPackage));
        when(deviceRepository.findByActiveTrueAndStationIdAndCompanyId("ST-001", "CO-001"))
                .thenReturn(List.of(device));
        when(sessionRepository.findFirstByVoucherCodeOrderByCreatedAtDesc(any()))
                .thenReturn(Optional.empty());
        when(sessionRepository.save(any(HotspotSession.class))).thenAnswer(invocation -> invocation.getArgument(0));

        List<HotspotSession> vouchers = hotspotSessionService.createManualVouchers(request);

        assertEquals(2, vouchers.size());
        assertEquals("ACTIVE", vouchers.get(0).getSessionStatus());
        assertEquals("ST-001", vouchers.get(0).getStationId());
        assertEquals("CO-001", vouchers.get(0).getCompanyId());
        assertEquals(8, vouchers.get(0).getVoucherCode().length());
        assertEquals(3, vouchers.get(0).getConcurrentUserLimit());
        verify(hotspotRadiusService, times(2)).createHotspotUser(any(), eq("2M/5M"), any(), eq(3));
    }
}
