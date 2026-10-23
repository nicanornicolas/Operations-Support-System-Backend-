package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.networkdevice.util.WireGuardInterface;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RouterContactTest {

    private static final Instant NOW = Instant.parse("2026-10-20T09:00:00Z");

    private static UplinkStore.Check check(String status, Integer handshakeAgeS, String probeError) {
        return check(status, handshakeAgeS, probeError, null, null);
    }

    private static UplinkStore.Check check(String status, Integer handshakeAgeS, String probeError,
                                           String uplinkInterface, String wanList) {
        return new UplinkStore.Check(67, "Beesmart K - Tukutane", "CMP-BST-002", NOW.minusSeconds(30), "AUTO", null,
                status, "reason", "10.8.16.7", "102.204.179.18", "Telcoptics", handshakeAgeS, 60, 12,
                null, null, null, null, null, null, probeError,
                null, null, null, uplinkInterface, wanList, null, null, null, null, null, null);
    }

    private static RouterContact contact(UplinkStore.Check latest, Instant contactLostAt, Boolean serverHasTunnel,
                                         Boolean serverKeyMatches, boolean ztp, Boolean recordHasKey, int completed,
                                         RouterContact.SetupCommand command) {
        return new RouterContact(67, "Beesmart K - Tukutane", "10.8.16.7", latest, NOW.minus(Duration.ofDays(14)),
                NOW.minusSeconds(40), NOW.minusSeconds(90), NOW.minusSeconds(60), contactLostAt,
                "102.204.179.18", "Telcoptics", NOW.minus(Duration.ofDays(10)), null, null, null,
                serverHasTunnel, serverKeyMatches, ztp, recordHasKey, completed, command, List.of());
    }

    private static List<String> texts(RouterContact c) {
        return c.findings(NOW).stream().map(f -> f.level() + " " + f.text()).toList();
    }

    @Test
    void aRouterInFullContactHasNothingToSay() {
        RouterContact c = contact(check("UP", 40, null), null, true, true, true, true, 1, null);
        assertThat(c.findings(NOW)).isEmpty();
    }

    @Test
    void aRecordThatLostItsKeyIsTheFirstThingSaid() {
        // Beesmart K - Tukutane on 16 Oct: the health check wrote the key away
        RouterContact c = contact(check("DOWN", 80_000, null), NOW.minus(Duration.ofDays(3)), true, null, true, false, 1, null);
        List<String> found = texts(c);
        assertThat(found.get(0)).startsWith("RED This router's record has lost its tunnel key");
        assertThat(found).anyMatch(t -> t.startsWith("RED No contact since 17 Oct 12:00"));
    }

    @Test
    void aSilentSiteIsToldToCallTheSiteNotToResetTheRouter() {
        RouterContact c = contact(check("DOWN", 80_000, null), Instant.parse("2026-10-17T12:46:00Z"), true, true, true, true, 1, null);
        assertThat(texts(c)).singleElement().asString()
                .contains("No contact since 17 Oct 15:46")
                .contains("Call the site")
                .contains("Do not reset or reconfigure the router");
    }

    @Test
    void contactLostBeforeTheStoredChecksSaysSo() {
        RouterContact c = contact(check("DOWN", null, null), null, true, true, true, true, 1, null);
        assertThat(texts(c)).singleElement().asString().contains("No contact since before 6 Oct");
    }

    @Test
    void aTunnelUpThatCannotBeLoggedInToIsAChangeOnTheRouter() {
        // Tukutane, 17 Oct 15:46: tunnel up, customers signing in, management login refused
        RouterContact c = contact(check("UP", 40, RouterUplinkCollector.LOGIN_FAILED), null, true, true, true, true, 1, null);
        assertThat(texts(c)).singleElement().asString()
                .startsWith("AMBER The tunnel is up, but the system cannot log in to the router (last worked 20 Oct 11:59)")
                .contains("do not reset the router");
    }

    @Test
    void aWanListThatMissesTheRealUplinkIsAFirewallGap() {
        // BEDAK-UJAMAA 2, 23 Oct: internet on a VLAN of the SFP port, list still holding ether1
        RouterContact c = contact(check("SLOW", 40, null, "INTERNET_VLAN_2755", "ether1"), null, true, true, true, true, 1, null);
        assertThat(texts(c)).singleElement().asString()
                .startsWith("AMBER The internet leaves by INTERNET_VLAN_2755, but the \"ibs-wan\" list holds ether1")
                .contains("Do not run the setup command again");
    }

    @Test
    void aRouterWithoutTheListIsNotAFinding() {
        // hand-built routers (ADRINOLD-WESTLANDS) have no ibs-wan list: the uplink panel says so, not the contact panel
        RouterContact c = contact(check("UP", 40, null, "ether1", ""), null, true, true, true, true, 1, null);
        assertThat(c.findings(NOW)).isEmpty();
    }

    @Test
    void aSlowRouterIsInContact() {
        RouterContact c = contact(check("SLOW", 40, RouterUplinkCollector.LOGIN_FAILED), null, true, true, true, true, 1, null);
        assertThat(texts(c)).singleElement().asString().startsWith("AMBER The tunnel is up, but the system cannot log in");
    }

    @Test
    void aMissingServerTunnelIsForThePlatformAdmin() {
        RouterContact c = contact(check("DOWN", null, null), NOW.minusSeconds(600), false, null, true, true, 1, null);
        assertThat(texts(c)).first().asString().contains("The server does not hold this router's tunnel")
                .contains("restart ibs-api");
    }

    @Test
    void aServerTunnelWithAnotherKeyIsPointedOut() {
        RouterContact c = contact(check("UP", 40, null), null, true, false, true, true, 2, null);
        assertThat(texts(c)).singleElement().asString().startsWith("AMBER The tunnel on the server uses a different key");
    }

    @Test
    void aRecentChangeOfPublicAddressIsShown() {
        RouterContact c = new RouterContact(67, "Beesmart K - Tukutane", "10.8.16.7", check("UP", 40, null),
                NOW.minus(Duration.ofDays(14)), NOW, NOW, NOW, null, "41.90.1.2", "Safaricom",
                Instant.parse("2026-10-19T05:00:00Z"), "102.204.179.18", "Telcoptics", Instant.parse("2026-10-19T04:59:00Z"),
                true, true, true, true, 1, null, List.of());
        assertThat(texts(c)).singleElement().asString()
                .isEqualTo("INFO The router's public address changed on 19 Oct 08:00: was 102.204.179.18 (Telcoptics), "
                        + "now 41.90.1.2 (Safaricom). The site's internet now comes from another source or provider.");
    }

    @Test
    void aCommandNeverFetchedOnARouterNeverLinkedIsPointedOut() {
        // Beesmart C Ukunda: command made 18 Oct, never fetched
        RouterContact.SetupCommand never = new RouterContact.SetupCommand("PENDING", Instant.parse("2026-10-18T07:00:00Z"),
                null, null, Instant.parse("2026-10-18T08:00:00Z"));
        RouterContact c = contact(check("UNKNOWN", null, null), null, false, null, true, null, 0, never);
        assertThat(texts(c)).anyMatch(t -> t.startsWith("AMBER The setup command issued 18 Oct 10:00 expired without the router fetching it"));
    }

    @Test
    void anUnusedCommandOnALinkedRouterIsNotAProblem() {
        // part 8 of the guide: a station change issues a command that is never run
        RouterContact.SetupCommand unused = new RouterContact.SetupCommand("EXPIRED", NOW.minus(Duration.ofDays(2)),
                null, null, NOW.minus(Duration.ofDays(2)).plusSeconds(3600));
        RouterContact c = contact(check("UP", 40, null), null, true, true, true, true, 1, unused);
        assertThat(c.findings(NOW)).isEmpty();
    }

    @Test
    void aScriptFetchedButNeverFinishedIsForTheTechnician() {
        RouterContact.SetupCommand fetched = new RouterContact.SetupCommand("DELIVERED", NOW.minus(Duration.ofHours(3)),
                NOW.minus(Duration.ofHours(3)), NOW.minus(Duration.ofHours(3)), NOW.minus(Duration.ofHours(2)));
        RouterContact c = contact(check("DOWN", null, null), NOW.minus(Duration.ofHours(3)), true, true, true, true, 0, fetched);
        assertThat(texts(c)).anyMatch(t -> t.startsWith("AMBER The router fetched its setup script on 20 Oct 09:00"));
    }

    @Test
    void theServiceUsesTheServersLiveHandshakeAndAddress() {
        UplinkStore uplinkStore = mock(UplinkStore.class);
        RouterContactStore store = mock(RouterContactStore.class);
        WireGuardInterface wg = mock(WireGuardInterface.class);
        NetworkRouter router = new NetworkRouter();
        router.setIdxno(67L);
        router.setName("Beesmart K - Tukutane");
        router.setVpnIp("10.8.16.7/32");

        UplinkStore.Check latest = check("DOWN", 4000, null);
        when(uplinkStore.latest(isNull(), eq(67L))).thenReturn(List.of(latest));
        when(store.signals(67L)).thenReturn(new RouterContactStore.Signals(NOW.minus(Duration.ofDays(14)),
                NOW.minusSeconds(4000), NOW.minusSeconds(5000), NOW.minusSeconds(6000), NOW.minusSeconds(3000)));
        when(store.device(67L)).thenReturn(new RouterContactStore.Device(67, true, "keyK", 2, 1, null));
        when(store.previousAddress(anyLong(), any())).thenReturn(null);
        when(store.addressSince(eq(67L), eq("41.90.1.2"), isNull())).thenReturn(NOW.minus(Duration.ofDays(1)));
        when(store.firstCheckAfter(67L, NOW.minusSeconds(3000))).thenReturn(NOW.minusSeconds(2940));
        when(wg.isMock()).thenReturn(false);
        when(wg.peerStatus()).thenReturn(Map.of("10.8.16.7",
                new WireGuardInterface.PeerStatus("keyK", "41.90.1.2", 51820, NOW.minusSeconds(100), 1, 1)));

        RouterContact c = new RouterContactService(uplinkStore, store, wg, Clock.fixed(NOW, ZoneOffset.UTC)).contact(router);

        assertThat(c.tunnelIp()).isEqualTo("10.8.16.7");
        assertThat(c.lastTunnelAt()).isEqualTo(NOW.minusSeconds(100));
        assertThat(c.publicIp()).isEqualTo("41.90.1.2");
        assertThat(c.provider()).isNull();
        assertThat(c.serverHasTunnel()).isTrue();
        assertThat(c.serverKeyMatches()).isTrue();
        assertThat(c.contactLostAt()).isEqualTo(NOW.minusSeconds(2940));
        assertThat(c.linkedByZtp()).isTrue();
        assertThat(c.findings()).isNotEmpty();
    }

    @Test
    void inMockModeTheServerTunnelIsUnknownNotMissing() {
        UplinkStore uplinkStore = mock(UplinkStore.class);
        RouterContactStore store = mock(RouterContactStore.class);
        WireGuardInterface wg = mock(WireGuardInterface.class);
        NetworkRouter router = new NetworkRouter();
        router.setIdxno(5L);
        router.setName("Adrinold");
        router.setVpnIp("10.8.1.11");
        when(uplinkStore.latest(isNull(), eq(5L))).thenReturn(List.of());
        when(store.signals(5L)).thenReturn(new RouterContactStore.Signals(null, null, null, null, null));
        when(wg.isMock()).thenReturn(true);

        RouterContact c = new RouterContactService(uplinkStore, store, wg, Clock.fixed(NOW, ZoneOffset.UTC)).contact(router);

        assertThat(c.serverHasTunnel()).isNull();
        assertThat(c.latest()).isNull();
        assertThat(c.findings()).isEmpty();
    }
}
