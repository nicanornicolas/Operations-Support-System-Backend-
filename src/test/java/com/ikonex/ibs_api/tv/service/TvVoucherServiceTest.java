package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.tv.dto.TvVoucherRedeemRequest;
import com.ikonex.ibs_api.tv.dto.TvVoucherRedeemResponse;
import com.ikonex.ibs_api.tv.exception.TvApiException;
import com.ikonex.ibs_api.tv.exception.TvErrorCodes;
import com.ikonex.ibs_api.tv.security.TvCaller;
import com.ikonex.ibs_api.tv.security.TvRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TvVoucherServiceTest {

    private static final String MAC = "AA:BB:CC:DD:EE:01";
    private static final String PHONE = "254712345678";
    private static final String COMPANY = "CMP-ADR-001";

    private HotspotSessionRepository sessions;
    private NetPackageRepository packages;
    private ServiceEntitlementRepository entitlements;
    private TvProvisioningService provisioning;
    private TvVoucherService service;
    private HotspotSession voucher;

    @BeforeEach
    void setUp() {
        sessions = mock(HotspotSessionRepository.class);
        packages = mock(NetPackageRepository.class);
        entitlements = mock(ServiceEntitlementRepository.class);
        provisioning = mock(TvProvisioningService.class);
        service = new TvVoucherService(sessions, packages, entitlements, provisioning,
                mock(HotspotSessionService.class), mock(TvRateLimiter.class));

        NetworkDevice router = new NetworkDevice();
        router.setId(11L);
        voucher = new HotspotSession();
        voucher.setVoucherCode("TV7K2M9Q");
        voucher.setMacAddress("TV7K2M9Q");
        voucher.setPackageId(5L);
        voucher.setCompanyId(COMPANY);
        voucher.setSessionStatus("ACTIVE");
        voucher.setDevice(router);
        voucher.setDeviceLocked(true);
        when(sessions.lockByVoucherCode("TV7K2M9Q")).thenReturn(List.of(voucher));
        when(packages.findById(5L)).thenReturn(Optional.of(NetPackage.builder()
                .idxno(5L).packageName("TV Monthly").serviceType("TV").price(new BigDecimal("500")).build()));
        ServiceEntitlement granted = new ServiceEntitlement();
        granted.setExpiresAt(LocalDateTime.of(2026, 11, 17, 12, 0));
        when(provisioning.provisionTvForPayment(any(), anyString(), anyString(), anyLong(), anyString(), any(), any(),
                anyString(), any())).thenReturn(granted);
    }

    private static TvCaller portal(Long routerId) {
        return new TvCaller(TvCaller.Kind.PORTAL, COMPANY, null, routerId, MAC, PHONE, null, null);
    }

    private static TvVoucherRedeemRequest request(String code) {
        TvVoucherRedeemRequest r = new TvVoucherRedeemRequest();
        r.setVoucherCode(code);
        return r;
    }

    @Test
    void portalRedemptionGrantsTvAccessAndMarksTheVoucherUsedWithoutAnExpiryOfItsOwn() {
        TvVoucherRedeemResponse response = service.redeem(request(" tv7k2m9q "), portal(11L), "10.50.50.7");

        verify(provisioning).provisionTvForPayment(isNull(), eq(PHONE), eq(MAC), eq(5L), eq(COMPANY), any(), eq(11L),
                eq("TVV-TV7K2M9Q"), any());
        assertEquals(MAC, voucher.getMacAddress());
        assertTrue(voucher.getRedeemedAt() != null);
        assertNull(voucher.getExpiresAt(), "the hotspot expiry sweep must never act on a TV voucher");
        assertFalse(response.isExtended());
        assertTrue(response.getTvAccessExpiresAt() != null);
    }

    @Test
    void aTvWithTimeLeftIsExtended() {
        when(entitlements.countByMacAddressAndStatus(MAC, EntitlementStatus.ACTIVE)).thenReturn(1L);
        assertTrue(service.redeem(request("TV7K2M9Q"), portal(11L), "ip").isExtended());
    }

    @Test
    void aVoucherSoldForOneRouterIsRefusedOnAnother() {
        TvApiException e = assertThrows(TvApiException.class,
                () -> service.redeem(request("TV7K2M9Q"), portal(12L), "ip"));
        assertEquals(TvErrorCodes.VOUCHER_WRONG_SITE, e.getCode());
        verify(provisioning, never()).provisionTvForPayment(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aUsedVoucherIsRefusedForAnotherTvAndIsANoOpForTheSameTv() {
        voucher.setRedeemedAt(LocalDateTime.now());
        voucher.setMacAddress("AA:BB:CC:DD:EE:99");
        assertEquals(TvErrorCodes.VOUCHER_USED, assertThrows(TvApiException.class,
                () -> service.redeem(request("TV7K2M9Q"), portal(11L), "ip")).getCode());

        voucher.setMacAddress(MAC);
        assertTrue(service.redeem(request("TV7K2M9Q"), portal(11L), "ip").isAlreadyRedeemed());
        verify(provisioning, never()).provisionTvForPayment(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aHotspotVoucherAndAnotherCompanysVoucherAreRefused() {
        when(packages.findById(5L)).thenReturn(Optional.of(NetPackage.builder().idxno(5L).serviceType("HOTSPOT").build()));
        assertEquals(TvErrorCodes.VOUCHER_NOT_TV, assertThrows(TvApiException.class,
                () -> service.redeem(request("TV7K2M9Q"), portal(11L), "ip")).getCode());

        voucher.setCompanyId("CMP-OTHER-001");
        assertEquals(TvErrorCodes.VOUCHER_NOT_FOUND, assertThrows(TvApiException.class,
                () -> service.redeem(request("TV7K2M9Q"), portal(11L), "ip")).getCode());
    }

    @Test
    void staffRedeemAgainstATypedMacOnAnyRouterOfTheCompany() {
        TvVoucherRedeemRequest r = request("TV7K2M9Q");
        r.setMacAddress("aa-bb-cc-dd-ee-01");
        r.setCustomerPhone("0712345678");
        TvCaller staff = new TvCaller(TvCaller.Kind.JWT, COMPANY, null, null, null, null, "admin@adrinold", "01");

        service.redeem(r, staff, "ip");

        verify(provisioning).provisionTvForPayment(isNull(), eq(PHONE), eq(MAC), eq(5L), eq(COMPANY), any(), eq(11L),
                anyString(), any());
    }

    @Test
    void aCustomerAccountCannotRedeemForATypedMac() {
        TvVoucherRedeemRequest r = request("TV7K2M9Q");
        r.setMacAddress(MAC);
        r.setCustomerPhone("0712345678");
        TvCaller customer = new TvCaller(TvCaller.Kind.JWT, COMPANY, null, null, null, null, "cust", "CUSTOMER");
        assertEquals(TvErrorCodes.TENANT_FORBIDDEN, assertThrows(TvApiException.class,
                () -> service.redeem(r, customer, "ip")).getCode());
    }
}
