package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.util.WireGuardInterface;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RouterUplinkCollectorTest {

    private static final Instant NOW = Instant.parse("2026-10-18T06:00:00Z");
    private static final UUID BEESMART_K = UUID.fromString("6c531a5d-293f-44a7-a3bf-219c47ca423e");

    private final NetworkRouterRepository routers = mock(NetworkRouterRepository.class);
    private final WireGuardInterface wireGuard = mock(WireGuardInterface.class);
    private final MikrotikClientManager mikrotik = mock(MikrotikClientManager.class);
    private final TenantRunner tenantRunner = mock(TenantRunner.class);
    private final UplinkStore store = mock(UplinkStore.class);
    private final IspLookup isp = mock(IspLookup.class);
    private final RouterUplinkCollector collector = new RouterUplinkCollector(routers, wireGuard, mikrotik, tenantRunner,
            store, isp, Clock.fixed(NOW, ZoneOffset.UTC), true, 60_000);

    @SuppressWarnings("unchecked")
    RouterUplinkCollectorTest() {
        when(tenantRunner.callAsPlatform(anyString(), any())).thenAnswer(i -> ((Supplier<Object>) i.getArgument(1)).get());
        doAnswer(i -> {
            ((Runnable) i.getArgument(2)).run();
            return null;
        }).when(tenantRunner).runForTenant(any(), anyString(), any());
        when(tenantRunner.tenantIdOf("CMP-BST-006")).thenReturn(BEESMART_K);
        when(isp.providerOf("102.204.179.18")).thenReturn("Telcoptics");
    }

    private static NetworkRouter tukutaneK() {
        NetworkRouter r = new NetworkRouter();
        r.setIdxno(100L);
        r.setName("Beesmart K - Tukutane");
        r.setCompanyId("CMP-BST-006");
        r.setVpnIp("10.8.16.7");
        r.setIpAddress("10.8.16.7");
        r.setRouterUsername("ibs");
        r.setRouterPassword("encrypted");
        return r;
    }

    @Test
    void aSilentTunnelIsRecordedAsDownWithoutLoggingInToTheRouter() throws Exception {
        NetworkRouter router = tukutaneK();
        var peer = new WireGuardInterface.PeerStatus("key", "102.204.179.18", 38631,
                NOW.minus(Duration.ofSeconds(42_564)), 0, 0);
        var radius = Map.of("10.8.16.7", new UplinkStore.RadiusActivity(Duration.ofHours(12), 0));

        UplinkStore.Check check = collector.check(router, Map.of("10.8.16.7", peer), radius, "AUTO", null);

        assertThat(check.status()).isEqualTo("DOWN");
        assertThat(check.publicIp()).isEqualTo("102.204.179.18");
        assertThat(check.provider()).isEqualTo("Telcoptics");
        assertThat(check.handshakeAgeS()).isEqualTo(42_564);
        verify(mikrotik, never()).openConnectionWithTimeout(anyString(), anyInt(), anyString(), anyString(), anyInt());
        ArgumentCaptor<UplinkStore.Check> saved = ArgumentCaptor.forClass(UplinkStore.Check.class);
        verify(store).record(saved.capture());
        assertThat(saved.getValue().routerId()).isEqualTo(100L);
        verify(tenantRunner).runForTenant(any(), anyString(), any());
    }

    @Test
    void aLiveTunnelIsCheckedFromInsideTheRouter() throws Exception {
        NetworkRouter router = tukutaneK();
        var peer = new WireGuardInterface.PeerStatus("key", "102.204.179.18", 38631, NOW.minusSeconds(30), 0, 0);
        when(mikrotik.openConnectionWithTimeout(anyString(), anyInt(), anyString(), anyString(), anyInt()))
                .thenThrow(new java.io.IOException("login refused"));

        UplinkStore.Check check = collector.check(router, Map.of("10.8.16.7", peer), Map.of(), "AUTO", null);

        verify(mikrotik).openConnectionWithTimeout("10.8.16.7", 8728, "ibs", "encrypted", RouterUplinkCollector.PROBE_TIMEOUT_MS);
        assertThat(check.status()).isEqualTo("UP");
        assertThat(check.probeError()).contains("could not be reached");
    }

    @Test
    void customerEquipmentAndRetiredRoutersAreNotSiteRouters() {
        NetworkRouter site = tukutaneK();
        NetworkRouter cpe = tukutaneK();
        cpe.setRouterRole("CPE");
        cpe.setVpnIp("10.10.10.10");
        NetworkRouter retired = tukutaneK();
        retired.setNodeStatus("RETIRED");

        assertThat(RouterUplinkCollector.isSiteRouter(site)).isTrue();
        assertThat(RouterUplinkCollector.isSiteRouter(cpe)).isFalse();
        assertThat(RouterUplinkCollector.isSiteRouter(retired)).isFalse();
    }

    @Test
    void aRouterOfAnUnknownCompanyIsNotStored() {
        NetworkRouter router = tukutaneK();
        router.setCompanyId("CMP-GONE");

        collector.check(router, Map.of(), Map.of(), "AUTO", null);

        verify(store, never()).record(any());
    }
}
