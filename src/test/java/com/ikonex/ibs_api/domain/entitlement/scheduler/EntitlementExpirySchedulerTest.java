package com.ikonex.ibs_api.domain.entitlement.scheduler;

import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.radius.coa.CoaResult;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Production, 22 Oct 2026: a TV's 24-hour package ran out and the TV stayed online. */
class EntitlementExpirySchedulerTest {

    private static final String MAC = "D8:74:EF:B3:0B:09";

    private ServiceEntitlementRepository entitlements;
    private RadiusCoaService coa;
    private HotspotSessionService hotspot;
    private JdbcTemplate jdbc;
    private EntitlementExpiryScheduler scheduler;
    private ServiceEntitlement tv;

    @BeforeEach
    void setUp() {
        entitlements = mock(ServiceEntitlementRepository.class);
        NetworkDeviceRepository devices = mock(NetworkDeviceRepository.class);
        coa = mock(RadiusCoaService.class);
        hotspot = mock(HotspotSessionService.class);
        jdbc = mock(JdbcTemplate.class);
        scheduler = new EntitlementExpiryScheduler(entitlements, devices, coa, hotspot, jdbc,
                mock(TenantRunner.class), mock(TransactionTemplate.class));
        NetworkDevice router = new NetworkDevice();
        router.setId(64L);
        when(devices.findById(64L)).thenReturn(Optional.of(router));
        tv = ServiceEntitlement.builder().id(UUID.randomUUID()).entitlementCode("ENT-1").macAddress(MAC)
                .routerId(64L).status(EntitlementStatus.ACTIVE).expiresAt(LocalDateTime.now().minusMinutes(5)).build();
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(0);
    }

    private void revoke() {
        ReflectionTestUtils.invokeMethod(scheduler, "revokeEntitlement", tv);
    }

    @Test
    void anExpiredTvIsEndedItsLoginRemovedFirstThenItIsDisconnected() {
        when(coa.disconnectSessionByNetworkDevice(eq(MAC), any())).thenReturn(CoaResult.ACK);

        revoke();

        assertEquals(EntitlementStatus.EXPIRED, tv.getStatus());
        // the expiring entitlement itself never counts as "another one still active"
        verify(entitlements).countByMacAddressAndStatusAndIdNotAndExpiresAtAfter(eq(MAC), eq(EntitlementStatus.ACTIVE),
                eq(tv.getId()), any());
        InOrder order = inOrder(jdbc, coa);
        order.verify(jdbc).update("DELETE FROM radcheck WHERE username = ?", MAC);
        order.verify(coa).disconnectSessionByNetworkDevice(eq(MAC), any());
    }

    @Test
    void aTvRenewedByAnotherEntitlementKeepsItsLogin() {
        when(entitlements.countByMacAddressAndStatusAndIdNotAndExpiresAtAfter(eq(MAC), eq(EntitlementStatus.ACTIVE),
                eq(tv.getId()), any())).thenReturn(1L);

        revoke();

        assertEquals(EntitlementStatus.EXPIRED, tv.getStatus());
        verify(jdbc, never()).update("DELETE FROM radcheck WHERE username = ?", MAC);
        verify(coa, never()).disconnectSessionByNetworkDevice(anyString(), any());
    }

    @Test
    void whenTheRouterRefusesTheDisconnectItIsRemovedOnTheRouterOrRetried() {
        when(coa.disconnectSessionByNetworkDevice(eq(MAC), any())).thenReturn(CoaResult.NAK);
        when(hotspot.removeActiveByMac(64L, MAC)).thenReturn(true);
        revoke();
        assertEquals(EntitlementStatus.EXPIRED, tv.getStatus());

        tv.setStatus(EntitlementStatus.ACTIVE);
        when(hotspot.removeActiveByMac(64L, MAC)).thenReturn(false);
        revoke();
        assertEquals(EntitlementStatus.ACTIVE, tv.getStatus(), "kept for the next sweep to try again");
    }
}
