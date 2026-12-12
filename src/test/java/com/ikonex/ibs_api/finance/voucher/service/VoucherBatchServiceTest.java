package com.ikonex.ibs_api.finance.voucher.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.finance.voucher.dto.GenerateVoucherBatchRequest;
import com.ikonex.ibs_api.finance.voucher.dto.VoucherBatchResponse;
import com.ikonex.ibs_api.finance.voucher.entity.VoucherBatch;
import com.ikonex.ibs_api.finance.voucher.repository.VoucherBatchRepository;
import com.ikonex.ibs_api.networkdevice.dto.ManualVoucherRequest;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdevice.service.VoucherIdempotencyService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.service.NetPackageGuard;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VoucherBatchServiceTest {

    private final VoucherBatchRepository voucherBatchRepository = mock(VoucherBatchRepository.class);
    private final HotspotSessionRepository hotspotSessionRepository = mock(HotspotSessionRepository.class);
    private final HotspotSessionService hotspotSessionService = mock(HotspotSessionService.class);
    private final AccountingService accountingService = mock(AccountingService.class);
    private final NetPackageGuard netPackageGuard = mock(NetPackageGuard.class);
    private final VoucherIdempotencyService voucherIdempotencyService = mock(VoucherIdempotencyService.class);
    private final NetworkDeviceRepository networkDeviceRepository = mock(NetworkDeviceRepository.class);

    private VoucherBatchService service() {
        when(voucherIdempotencyService.normalizeKey(any())).thenReturn(Optional.empty());
        return new VoucherBatchService(voucherBatchRepository, hotspotSessionService,
                hotspotSessionRepository, accountingService, netPackageGuard,
                voucherIdempotencyService, networkDeviceRepository);
    }

    private NetPackage pkg(Long idxno, boolean active, BigDecimal price) {
        NetPackage p = new NetPackage();
        p.setIdxno(idxno);
        p.setPackageName("Daily 1GB");
        p.setPrice(price);
        p.setActiveStatus(active);
        return p;
    }

    private GenerateVoucherBatchRequest request(int quantity) {
        GenerateVoucherBatchRequest r = new GenerateVoucherBatchRequest();
        r.setPackageId(1L);
        r.setQuantity(quantity);
        r.setChannel("CASH");
        return r;
    }

    private HotspotSession session(Long deviceId) {
        NetworkDevice device = new NetworkDevice();
        device.setId(deviceId);
        HotspotSession s = new HotspotSession();
        s.setDevice(device);
        s.setStationId("3");
        return s;
    }

    @Test
    void paidBatchMintsSessionsPersistsBatchAndPostsGl() {
        when(netPackageGuard.requireSellable(eq(1L), eq("CMP-A"), eq(NetPackageGuard.Product.HOTSPOT)))
                .thenReturn(pkg(1L, true, new BigDecimal("50.00")));
        VoucherBatch saved = VoucherBatch.builder()
                .id(UUID.randomUUID())
                .batchNumber("VB-CMP-A-2026-123456")
                .companyId("CMP-A")
                .packageId(1L)
                .packageName("Daily 1GB")
                .quantity(3)
                .unitPrice(new BigDecimal("50.00"))
                .totalValue(new BigDecimal("150.00"))
                .channel("CASH")
                .status("ACTIVE")
                .createdByUsername("ops1")
                .build();
        when(hotspotSessionService.generateVoucherCodes(3, null, 8)).thenReturn(List.of("A1", "B2", "C3"));
        when(hotspotSessionService.createManualVouchers(any(ManualVoucherRequest.class), anyList()))
                .thenReturn(List.of(session(9L), session(9L), session(9L)));
        when(voucherBatchRepository.saveAndFlush(any(VoucherBatch.class))).thenReturn(saved);

        VoucherBatchResponse response = service().generateBatch(request(3), "ops1", "CMP-A");

        assertNotNull(response.getBatchId());
        assertEquals(3, response.getQuantity());
        assertEquals(new BigDecimal("150.00"), response.getTotalValue());
        assertEquals("CASH", response.getChannel());

        verify(hotspotSessionService).createManualVouchers(any(ManualVoucherRequest.class), eq(List.of("A1", "B2", "C3")));
        verify(accountingService).postManualPayment(eq(saved.getId()), eq("MANUAL_VOUCHER"),
                eq(new BigDecimal("150.00")), any(FinancialDimensions.class),
                eq("1130"), eq("4100"));
    }

    @Test
    void bankBatchPostsDr1120() {
        when(netPackageGuard.requireSellable(eq(1L), eq("CMP-A"), eq(NetPackageGuard.Product.HOTSPOT)))
                .thenReturn(pkg(1L, true, new BigDecimal("50.00")));
        VoucherBatch saved = VoucherBatch.builder()
                .id(UUID.randomUUID())
                .batchNumber("VB-1")
                .companyId("CMP-A")
                .packageId(1L)
                .packageName("Daily 1GB")
                .quantity(2)
                .unitPrice(new BigDecimal("50.00"))
                .totalValue(new BigDecimal("100.00"))
                .channel("BANK_TRANSFER")
                .status("ACTIVE")
                .createdByUsername("ops1")
                .build();
        when(hotspotSessionService.generateVoucherCodes(2, null, 8)).thenReturn(List.of("A1", "B2"));
        when(hotspotSessionService.createManualVouchers(any(ManualVoucherRequest.class), anyList()))
                .thenReturn(List.of(session(9L), session(9L)));
        when(voucherBatchRepository.saveAndFlush(any(VoucherBatch.class))).thenReturn(saved);

        GenerateVoucherBatchRequest req = request(2);
        req.setChannel("BANK_TRANSFER");
        service().generateBatch(req, "ops1", "CMP-A");
        verify(accountingService).postManualPayment(eq(saved.getId()), eq("MANUAL_VOUCHER"),
                any(), any(), eq("1120"), eq("4100"));
    }

    @Test
    void noPricePackageMintsBatchWithoutGl() {
        when(netPackageGuard.requireSellable(eq(1L), eq("CMP-A"), eq(NetPackageGuard.Product.HOTSPOT)))
                .thenReturn(pkg(1L, true, null));
        VoucherBatch saved = VoucherBatch.builder()
                .id(UUID.randomUUID())
                .batchNumber("VB-2")
                .companyId("CMP-A")
                .packageId(1L)
                .packageName("Daily 1GB")
                .quantity(2)
                .unitPrice(BigDecimal.ZERO)
                .totalValue(BigDecimal.ZERO)
                .channel("CASH")
                .status("ACTIVE")
                .createdByUsername("ops1")
                .build();
        when(hotspotSessionService.generateVoucherCodes(2, null, 8)).thenReturn(List.of("A1", "B2"));
        when(hotspotSessionService.createManualVouchers(any(ManualVoucherRequest.class), anyList()))
                .thenReturn(List.of(session(9L), session(9L)));
        when(voucherBatchRepository.saveAndFlush(any(VoucherBatch.class))).thenReturn(saved);

        service().generateBatch(request(2), "ops1", "CMP-A");
        verify(accountingService, never()).postManualPayment(any(), any(), any(), any(), any(), any());
    }

    @Test
    void quantityOver500Rejected() {
        ApiException ex = assertThrows(ApiException.class,
                () -> service().generateBatch(request(501), "ops1", "CMP-A"));
        assertEquals(400, ex.getStatus().value());
    }
}
