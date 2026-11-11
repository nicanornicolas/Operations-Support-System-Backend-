package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;
import com.ikonex.ibs_api.networkdevice.service.WireGuardService;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Owner, 2026-10-09 (kept 2026-11-11): a router with history is retired; one without is deleted. */
class EdgeRouterRemovalServiceTest {

    private final NetworkRouterRepository routers = mock(NetworkRouterRepository.class);
    private final NetworkDeviceRepository devices = mock(NetworkDeviceRepository.class);
    private final NetworkDeviceService deviceService = mock(NetworkDeviceService.class);
    private final WireGuardService wireGuard = mock(WireGuardService.class);
    private final TunnelIpAllocator tunnels = mock(TunnelIpAllocator.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EdgeRouterRemovalService service =
            new EdgeRouterRemovalService(routers, devices, deviceService, wireGuard, tunnels, jdbc);

    private NetworkRouter router;

    @BeforeEach
    void setUp() {
        router = new NetworkRouter();
        router.setIdxno(111L);
        router.setName("BEDAK - KONA MBAYA");
        router.setCompanyId("CMP-BDK-001");
        router.setIpAddress("10.8.16.1");
        router.setVpnIp("10.8.16.1");
        router.setWireguardPublicKey("pubkey=");
        router.setStatus(true);
        when(routers.findById(111L)).thenReturn(Optional.of(router));
        when(devices.findAll()).thenReturn(List.of());
        when(devices.findByIpAddress(anyString())).thenReturn(Optional.empty());
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq(111L))).thenReturn(0L);
    }

    @Test
    void aRouterWithNoHistoryIsDeletedAndItsTunnelFreed() {
        EdgeRouterRemovalService.Outcome outcome = service.remove(router);

        assertThat(outcome.retired()).isFalse();
        verify(routers).delete(router);
        verify(wireGuard).removePeer("pubkey=");
        verify(tunnels).release("10.8.16.1");
    }

    @Test
    void aRouterWithOutagesOrTicketsIsRetiredNotDeleted() {
        when(jdbc.queryForObject(eq("SELECT count(*) FROM network_outages WHERE router_idxno = ?"), eq(Long.class), eq(111L)))
                .thenReturn(12L);

        EdgeRouterRemovalService.Outcome outcome = service.remove(router);

        assertThat(outcome.retired()).isTrue();
        verify(routers, never()).delete(router);
        assertThat(router.getNodeStatus()).isEqualTo("RETIRED");
        assertThat(router.getStatus()).isFalse();
        assertThat(router.getName()).isEqualTo("BEDAK - KONA MBAYA-RETIRED");
        assertThat(router.getIpAddress()).isEqualTo("10.8.16.1 (retired #111)");
        assertThat(router.getVpnIp()).isNull();
        verify(tunnels).release("10.8.16.1");
    }

    @Test
    void itsMikroTikRecordGoesThroughTheSameRuleAndCustomerHistoryRetiresBoth() {
        NetworkDevice device = new NetworkDevice();
        device.setId(65L);
        device.setVpnIp("10.8.16.1");
        device.setCompanyId("CMP-BDK-001");
        device.setActive(true);
        when(devices.findAll()).thenReturn(List.of(device));
        when(deviceService.deleteDevice(65L)).thenReturn(Map.of("retired", true));

        EdgeRouterRemovalService.Outcome outcome = service.remove(router);

        verify(deviceService).deleteDevice(65L);
        assertThat(outcome.retired()).isTrue();
        verify(routers, never()).delete(router);
    }

    @Test
    void aTableThatCannotBeReadCountsAsHistory() {
        when(jdbc.queryForObject(eq("SELECT count(*) FROM tickets WHERE router_id = ?"), eq(Long.class), eq(111L)))
                .thenThrow(new RuntimeException("relation does not exist"));

        assertThat(service.remove(router).retired()).isTrue();
        verify(routers, never()).delete(router);
    }
}
