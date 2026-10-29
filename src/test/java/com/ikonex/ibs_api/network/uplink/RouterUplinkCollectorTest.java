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

    private static Map<String, String> re(String... kv) {
        Map<String, String> row = new java.util.HashMap<>();
        row.put(".reply", "!re");
        for (int i = 0; i < kv.length; i += 2) row.put(kv[i], kv[i + 1]);
        return row;
    }

    /** A router whose internet is a VLAN on its SFP port while its ibs-wan list holds ether1 (BEDAK-UJAMAA 2). */
    private static com.ikonex.ibs_api.networkdevice.client.MikrotikConnection ujamaa2(int pingMs) {
        return mock(com.ikonex.ibs_api.networkdevice.client.MikrotikConnection.class, inv -> {
            if (!"executeCommand".equals(inv.getMethod().getName())) return null;
            String command = inv.getArgument(0);
            return switch (command) {
                case "/ip/route/print" -> java.util.List.of(re("dst-address", "0.0.0.0/0", "routing-table", "main",
                        "immediate-gw", "102.215.79.140%INTERNET_VLAN_2755", "active", "true"));
                case "/interface/list/member/print" -> java.util.List.of(re("list", "ibs-wan", "interface", "ether1"));
                case "/interface/print" -> java.util.List.of(re("name", "ether1", "running", "false"),
                        re("name", "INTERNET_VLAN_2755", "running", "true"));
                case "/ping" -> java.util.List.of(re("seq", "9", "time", pingMs + "ms", "sent", "10", "received", "10",
                        "packet-loss", "0", "avg-rtt", pingMs + "ms"));
                case "/interface/monitor-traffic" -> java.util.List.of(re("rx-bits-per-second", "30000000",
                        "tx-bits-per-second", "4000000"));
                default -> java.util.List.of();
            };
        });
    }

    @Test
    void theRealUplinkIsMeasuredAndAStaleListIsNotAVerdict() throws Exception {
        NetworkRouter router = tukutaneK();
        var peer = new WireGuardInterface.PeerStatus("key", "102.215.79.141", 5000, NOW.minusSeconds(30), 0, 0);
        when(mikrotik.openConnectionWithTimeout(anyString(), anyInt(), anyString(), anyString(), anyInt()))
                .thenReturn(ujamaa2(7));

        UplinkStore.Check check = collector.check(router, Map.of("10.8.16.7", peer), Map.of(), "AUTO", null);

        assertThat(check.status()).isEqualTo("UP");
        assertThat(check.wanRunning()).isTrue();
        assertThat(check.uplinkInterface()).isEqualTo("INTERNET_VLAN_2755");
        assertThat(check.wanRxBps()).isEqualTo(30_000_000L);
        assertThat(check.pingSent()).isEqualTo(10);
        assertThat(check.endpointPort()).isEqualTo(5000);
        assertThat(check.drift()).contains("holds ether1");
    }

    @Test
    void theVerdictIsDrawnFromTheStoredWindowAgainstTheBaseline() throws Exception {
        NetworkRouter router = tukutaneK();
        var peer = new WireGuardInterface.PeerStatus("key", "102.215.79.141", 5000, NOW.minusSeconds(30), 0, 0);
        when(mikrotik.openConnectionWithTimeout(anyString(), anyInt(), anyString(), anyString(), anyInt()))
                .thenReturn(ujamaa2(49));
        java.util.List<UplinkWindow.Sample> stored = new java.util.ArrayList<>();
        for (int m = 14; m >= 1; m--) {
            stored.add(new UplinkWindow.Sample(NOW.minusSeconds(m * 60L), 10, m % 4 == 0 ? 10 : 0, 49,
                    "102.215.79.141", 5000));
        }
        when(store.recent(org.mockito.ArgumentMatchers.eq(100L), any())).thenReturn(stored);
        when(store.baselineMs(100L)).thenReturn(6);

        UplinkStore.Check check = collector.check(router, Map.of("10.8.16.7", peer), Map.of(), "AUTO", null);

        assertThat(check.status()).isEqualTo("SLOW");
        assertThat(check.reason()).contains("49 ms against 6 ms");
        assertThat(check.baselineMs()).isEqualTo(6);
        assertThat(check.windowLossPct()).isEqualTo(2); // 3 of 150
        assertThat(check.reconnects()).isZero();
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
