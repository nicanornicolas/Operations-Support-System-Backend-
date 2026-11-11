package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A router with customer history is retired, never deleted; one without is deleted. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class NetworkDeviceRetirementTest {

    private static final String ADR = "CMP-ADR-001";

    @Mock NetworkDeviceRepository deviceRepository;
    @Mock HotspotSessionRepository hotspotSessionRepository;
    @Mock PppoeAccountRepository pppoeAccountRepository;
    @Mock ProvisioningSessionRepository provisioningSessionRepository;
    @Mock WireGuardService wireGuardService;
    @Mock TunnelIpAllocator tunnelIpAllocator;
    @Mock NetworkRouterRepository networkRouterRepository;
    @InjectMocks NetworkDeviceService service;

    private NetworkDevice device;

    @BeforeEach
    void setUp() {
        device = new NetworkDevice();
        device.setId(61L);
        device.setName("Beesmart-Westlands");
        device.setIpAddress("10.8.16.2");
        device.setVpnIp("10.8.16.2");
        device.setCompanyId(ADR);
        device.setActive(true);
        device.setWireguardPublicKey("KEY=");
        device.setWireguardStatus("CONNECTED");
        when(deviceRepository.findById(61L)).thenReturn(Optional.of(device));
        when(deviceRepository.findByNameAndCompanyId(any(), any())).thenReturn(Optional.empty());
        when(networkRouterRepository.findByVpnIpAndCompanyId("10.8.16.2", ADR)).thenReturn(List.of());
    }

    @Test
    void routerWithHotspotHistoryIsRetiredAndItsNameAddressAndPeerAreFreed() {
        when(hotspotSessionRepository.countByDeviceId(61L)).thenReturn(98L);
        NetworkRouter companion = new NetworkRouter();
        companion.setIpAddress("10.8.16.2");
        companion.setVpnIp("10.8.16.2");
        when(networkRouterRepository.findByVpnIpAndCompanyId("10.8.16.2", ADR)).thenReturn(List.of(companion));

        Map<String, Object> result = service.deleteDevice(61L);

        assertEquals(true, result.get("retired"));
        assertEquals("Beesmart-Westlands", result.get("name"));
        verify(deviceRepository, never()).delete(any(NetworkDevice.class));
        assertFalse(device.getActive());
        assertEquals("Beesmart-Westlands-RETIRED", device.getName());
        assertEquals("10.8.16.2 (retired #61)", device.getIpAddress());
        assertNull(device.getVpnIp());
        assertNull(device.getWireguardPublicKey());
        assertEquals("RETIRED", device.getWireguardStatus());
        assertNull(companion.getVpnIp());
        assertEquals("10.8.16.2 (retired #61)", companion.getIpAddress());
        verify(wireGuardService).removePeer("KEY=");
        verify(tunnelIpAllocator).release("10.8.16.2");
    }

    @Test
    void routerWithoutHistoryIsDeletedOutright() {
        when(hotspotSessionRepository.countByDeviceId(61L)).thenReturn(0L);

        Map<String, Object> result = service.deleteDevice(61L);

        assertEquals(false, result.get("retired"));
        verify(deviceRepository).delete(device);
        verify(wireGuardService).removePeer("KEY=");
        verify(tunnelIpAllocator).release("10.8.16.2");
    }

    @Test
    void aRecordThatLostItsKeyStillHasItsCommandsTunnelRemoved() {
        // production, 20 Oct: Beesmart-Westlands had no key on its record; the server still
        // held 10.8.16.2 under the key of its one command
        device.setWireguardPublicKey(null);
        com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession command =
                new com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession();
        command.setWireguardPublicKey("COMMAND-KEY=");
        when(provisioningSessionRepository.findByDeviceIdAndStatusIn(org.mockito.ArgumentMatchers.eq(61L), any()))
                .thenReturn(List.of(command));
        when(hotspotSessionRepository.countByDeviceId(61L)).thenReturn(0L);

        service.deleteDevice(61L);

        verify(wireGuardService).removePeer("COMMAND-KEY=");
        verify(provisioningSessionRepository).deleteByDeviceId(61L);
    }

    @Test
    void routerWithActivePppoeCustomersIsRefusedAndNothingChanges() {
        when(pppoeAccountRepository.countByNetworkDeviceIdAndIsActiveTrue(61L)).thenReturn(3L);
        when(pppoeAccountRepository.countByNetworkDeviceId(61L)).thenReturn(3L);

        ApiException ex = assertThrows(ApiException.class, () -> service.deleteDevice(61L));

        assertTrue(ex.getMessage().contains("3 active PPPoE customer(s)"));
        verify(wireGuardService, never()).removePeer(any());
        verify(deviceRepository, never()).delete(any(NetworkDevice.class));
        assertEquals("Beesmart-Westlands", device.getName());
    }

    @Test
    void routerWithOnlyInactivePppoeAccountsIsRetiredNotDeleted() {
        // owner, 2026-11-11: closed PPPoE accounts are history, like hotspot sessions
        when(pppoeAccountRepository.countByNetworkDeviceIdAndIsActiveTrue(61L)).thenReturn(0L);
        when(pppoeAccountRepository.countByNetworkDeviceId(61L)).thenReturn(2L);

        Map<String, Object> result = service.deleteDevice(61L);

        assertEquals(Boolean.TRUE, result.get("retired"));
        verify(deviceRepository, never()).delete(any(NetworkDevice.class));
        assertEquals("Beesmart-Westlands-RETIRED", device.getName());
    }

    @Test
    void anAlreadyRetiredNameGetsTheRouterIdAppended() {
        when(hotspotSessionRepository.countByDeviceId(61L)).thenReturn(1L);
        when(deviceRepository.findByNameAndCompanyId("Beesmart-Westlands-RETIRED", ADR))
                .thenReturn(Optional.of(new NetworkDevice()));

        service.deleteDevice(61L);

        assertEquals("Beesmart-Westlands-RETIRED-61", device.getName());
    }
}
