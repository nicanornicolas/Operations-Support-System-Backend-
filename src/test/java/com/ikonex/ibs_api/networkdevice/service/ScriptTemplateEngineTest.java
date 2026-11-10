package com.ikonex.ibs_api.networkdevice.service;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScriptTemplateEngineTest {
    private ScriptTemplateEngine configured() {
        ScriptTemplateEngine engine = new ScriptTemplateEngine();
        ReflectionTestUtils.setField(engine, "jwtSecret", "TestOnlyJwtSigningSecretMustHaveAtLeastThirtyTwoCharacters");
        ReflectionTestUtils.setField(engine, "radiusSecret", "repository-configured-radius-secret");
        ReflectionTestUtils.setField(engine, "serverPublicKey", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        ReflectionTestUtils.setField(engine, "serverEndpoint", "198.51.100.10:51820");
        ReflectionTestUtils.setField(engine, "tunnelCidr", "10.8.0.0/16");
        ReflectionTestUtils.setField(engine, "controllerTunnelIp", "10.8.0.1");
        return engine;
    }

    private ScriptTemplateEngine.ScriptParameters parameters(boolean hotspot, boolean pppoe, String loginPageUrl) {
        return parameters(hotspot, pppoe, loginPageUrl, null, List.of());
    }

    private ScriptTemplateEngine.ScriptParameters parameters(boolean hotspot, boolean pppoe, String loginPageUrl,
                                                             String expectedUplink, List<String> downlinks) {
        return new ScriptTemplateEngine.ScriptParameters("edge-\"one", "ibs$api", "pass$word", "community",
                "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=", "10.8.16.7", expectedUplink, hotspot, pppoe,
                List.of("portal.example.test", "api.example.test"), loginPageUrl,
                "https://api.example.test/api/v1/provision/bootstrap/complete?token=abc", false, downlinks);
    }

    @Test
    void issuesPurposeBoundToken() {
        ScriptTemplateEngine engine = configured();
        String token = engine.generateBootstrapJwt(5L, "company-a", "session-a", LocalDateTime.now().plusHours(1));
        Claims claims = engine.parseBootstrapJwt(token);
        assertEquals("ZTP_BOOTSTRAP", claims.get("purpose", String.class));
        assertEquals("session-a", claims.getId());
    }

    /** The script with every guarded hotspot block written out as the router runs it after :parse. */
    private static String decoded(String script) {
        String open = ":local ibsSection [:parse \"";
        StringBuilder out = new StringBuilder();
        int from = 0;
        for (int start = script.indexOf(open); start >= 0; start = script.indexOf(open, from)) {
            out.append(script, from, start);
            int i = start + open.length();
            for (; script.charAt(i) != '"'; i++) {
                char c = script.charAt(i);
                if (c == '\\') {
                    char n = script.charAt(++i);
                    out.append(n == 'n' ? '\n' : n);
                } else {
                    out.append(c);
                }
            }
            from = i + 2; // past the closing quote and bracket
        }
        return out.append(script.substring(from)).toString();
    }

    @Test
    void rendersTheFlatBridgeProfileWithEscapedValues() {
        String script = decoded(configured().compile(parameters(true, true,
                "https://api.example.test/api/v1/hotspot/branding/router/rid/login.html?sig=s")));

        assertFalse(script.contains("{{"), "every placeholder is filled in");
        assertTrue(script.contains("/system identity set name=\"edge-\\\"one\""));
        assertTrue(script.contains("/user add name=\"ibs\\$api\" group=\"ibs-api-policy\" password=\"pass\\$word\""));
        // management stays on the tunnel; www stays open for the hotspot redirect
        assertTrue(script.contains("/ip service set www port=80 address=\"\" disabled=no"));
        assertTrue(script.contains("/ip service set api port=8728 address=\"10.8.0.0/16\" disabled=no"));
        // WinBox by MAC must survive for the technician; by IP it is held to the tunnel by the firewall
        assertTrue(script.contains("/ip service set winbox address=\"\" disabled=no"));
        assertTrue(script.indexOf("action=accept in-interface=\"wg-ibs\"") < script.indexOf("action=drop protocol=tcp dst-port=8291"));
        assertTrue(script.contains("/ip address add address=\"10.8.16.7/16\" interface=\"wg-ibs\""));
        assertTrue(script.contains("endpoint-address=\"198.51.100.10\" endpoint-port=51820"));
        // one untagged bridge, no VLANs
        assertTrue(script.contains("bridge=\"bridge-subscribers\" interface=$portName"));
        // split horizon: customer ports reach the router, never each other
        assertTrue(script.contains("interface=$portName horizon=1"));
        assertFalse(script.contains("vlan-id"));
        // a technician on a customer port keeps WinBox by MAC address
        assertTrue(script.contains("/interface list member add list=\"LAN\" interface=\"bridge-subscribers\""));
        assertTrue(script.contains("/tool mac-server mac-winbox set allowed-interface-list=LAN"));
        assertTrue(script.contains("/ip hotspot add name=\"hotspot-ibs\" interface=\"bridge-subscribers\""));
        assertTrue(script.contains("login-by=cookie,http-pap,http-chap,mac"));
        assertTrue(script.contains("/interface pppoe-server server add service-name=\"IBS-Broadband\" interface=\"bridge-subscribers\""));
        assertTrue(script.contains("remote-address=\"pppoe-pool\""));
        assertTrue(script.contains("/ip hotspot walled-garden ip add action=accept dst-host=\"portal.example.test\""));
        assertTrue(script.contains("dst-address=196.201.212.0/24"));
        assertTrue(script.contains("src-address=\"10.8.16.7\""));
        // a RADIUS entry stuck on its tunnel address after a restart is re-armed a minute later
        assertTrue(script.contains("/system scheduler add name=\"ibs-radius-rearm\" start-time=startup"));
        assertTrue(script.contains("/radius enable [find where address=\\\"10.8.0.1\\\"]"));
        assertTrue(script.contains("new-mss=1360"));
        // time servers by address, each on its own line before the API user is made
        assertTrue(script.contains(":do { /system ntp client servers add address=162.159.200.1 } on-error={}\n"));
        assertTrue(script.contains("add address=0.ke.pool.ntp.org } on-error={}\n:do { /user remove"));
        assertFalse(script.contains("{{timeServers}}"));
        // NAT and the firewall follow the uplink list, built from what the router detected
        assertTrue(script.contains(":foreach n in=$wanKeep do={ :do { /interface list member add list=\"ibs-wan\" interface=$n } on-error={} }"));
        assertTrue(script.contains("action=masquerade out-interface-list=\"ibs-wan\""));
        assertTrue(script.contains("action=drop in-interface-list=\"ibs-wan\""));
        assertTrue(script.contains("dst-path=($hsDir . \"/login.html\")"));
        assertTrue(script.contains("bootstrap/complete?token=abc"));
    }

    @Test
    void everyRemovalIsGuarded() {
        String script = decoded(configured().compile(parameters(true, true, "https://api.example.test/login.html")));
        for (String line : script.split("\n")) {
            if (!line.startsWith("#") && line.contains(" remove ")) {
                assertTrue(line.trim().startsWith(":do {") && line.contains("on-error={"), "unguarded removal: " + line);
            }
        }
    }

    @Test
    void servicesThatAreSwitchedOffAreLeftOut() {
        String pppoeOnly = configured().compile(parameters(false, true, null));
        assertFalse(pppoeOnly.contains("/ip hotspot"));
        assertFalse(pppoeOnly.contains("$hsDir"));
        assertTrue(pppoeOnly.contains("pppoe-server"));

        String hotspotOnly = configured().compile(parameters(true, false, null));
        assertFalse(hotspotOnly.contains("pppoe-server"));
        assertTrue(hotspotOnly.contains("no hotspot login page was issued"));
    }

    @Test
    void everyHotspotLineRunsOnlyWhereTheRouterHasAHotspot() {
        // hAP lite RB941 on RouterOS 7.20.8 smips has no /ip hotspot menu: an unguarded hotspot line
        // stopped the import before PPPoE, RADIUS, the firewall and the completion report
        String script = configured().compile(parameters(true, true, "https://api.example.test/login.html"));
        for (String line : script.split("\n")) {
            if (line.contains("/ip hotspot") && !line.trim().startsWith("#")) {
                assertTrue(line.contains(":parse \""), "hotspot line outside a guarded block: " + line);
            }
        }
        assertTrue(script.contains(":do { :local ibsProbe [:parse \"/ip hotspot print count-only\"]; $ibsProbe } "
                + "on-error={ :set ibsHasHotspot false }"));
        assertTrue(script.contains("this RouterOS has no hotspot"));
        assertTrue(script.indexOf("ibsHasHotspot true") < script.indexOf(":if ($ibsHasHotspot)"));
        // a phone asleep for 2 minutes (the RouterOS default) is no longer signed out (Nov 2026), and
        // the keepalive stays under the DHCP lease so a sleeping phone keeps its address
        String profile = lineOf(script, "/ip hotspot user profile set");
        assertTrue(profile.contains("[find] idle-timeout=none keepalive-timeout=30m"));
        assertTrue(lineOf(script, "name=\"hs-dhcp\"").contains("lease-time=1h"));
        // MAC login stays: TVs and the sign-in after payment depend on it; no mac-cookie
        assertTrue(lineOf(script, "/ip hotspot profile add").contains("login-by=cookie,http-pap,http-chap,mac "));
        assertFalse(script.contains("mac-cookie"));
        // PPPoE, RADIUS, the firewall and the report are outside every guard
        for (String marker : List.of("/interface pppoe-server server add", "/radius add", "/ip firewall nat add", "bootstrap/complete")) {
            assertFalse(lineOf(script, marker).contains(":parse"), marker + " must run on every router");
        }
    }

    @Test
    void theSubscriberNetworkIsBuiltOnEveryRouterAfterTheOldHotspotIsGone() {
        String script = configured().compile(parameters(true, true, "https://api.example.test/login.html"));
        // gateway address, pool and DHCP are plain lines: a router without a hotspot still serves the bridge
        for (String marker : List.of("/ip pool add name=\"hs-pool\"", "/ip address add address=10.50.50.1/24 interface=\"bridge-subscribers\"",
                "/ip dhcp-server add name=\"hs-dhcp\" interface=\"bridge-subscribers\"",
                "/ip dhcp-server network add address=10.50.50.0/24")) {
            assertTrue(script.contains(marker), "missing or guarded: " + marker);
            assertFalse(lineOf(script, marker).contains(":parse"), marker + " must not be guarded");
        }
        // the old hotspot holds the pool, so it is removed (guarded) before the pool is replaced,
        // and the new hotspot is made after the pool exists
        String plain = decoded(script);
        assertTrue(plain.indexOf("/ip hotspot remove [find]") < plain.indexOf(":do { /ip pool remove [find name=\"hs-pool\"]"));
        assertTrue(plain.indexOf("/ip pool add name=\"hs-pool\"") < plain.indexOf("/ip hotspot add name=\"hotspot-ibs\""));
    }

    @Test
    void aRouterWithoutAHotspotSaysSoInItsReport() {
        String script = configured().compile(parameters(true, true, "https://api.example.test/login.html"));
        assertTrue(script.contains(":local ibsReport \"https://api.example.test/api/v1/provision/bootstrap/complete?token=abc\"\n"
                + ":if (!$ibsHasHotspot) do={ :set ibsReport ($ibsReport . \"&hotspot=none\") }\n"
                + ":do { /tool fetch url=$ibsReport keep-result=no"));

        String pppoeOnly = configured().compile(parameters(false, true, null));
        assertFalse(pppoeOnly.contains("ibsHasHotspot"), "no probe, nothing to report");
        assertTrue(pppoeOnly.contains(":do { /tool fetch url=$ibsReport keep-result=no"));
    }

    @Test
    void anOlderRouterOsStopsBeforeTheFirstChange() {
        String script = configured().compile(parameters(true, true, null));
        int check = script.indexOf("IBS ZTP bootstrap rejected (ROUTEROS_TOO_OLD)");
        assertTrue(check > 0 && check < script.indexOf("# 0. The uplink"), "checked before anything else runs");
        assertTrue(script.contains(":error \"IBS ZTP: RouterOS 7 is required\""));
    }

    @Test
    void thePreflightShowsTheVersionFirst() {
        String preflight = ScriptTemplateEngine.preflightCommand(List.of());
        assertTrue(preflight.startsWith(":local v [/system resource get version]; :put (\"RouterOS: \" . $v); "));
        assertTrue(preflight.contains("STOP: this router needs RouterOS 7.14 or later"));
    }

    @Test
    void aGuardedBlockIsEscapedForRouterOs() {
        String block = ScriptTemplateEngine.whereHotspot("# a note\n:local hsDir \"hotspot\"\n/x set a=$hsDir b=\"c\\\\d\"\n");
        assertTrue(block.contains("# a note\n:if ($ibsHasHotspot) do={"), "comments stay outside the parsed text");
        assertTrue(block.contains("[:parse \":local hsDir \\\"hotspot\\\"\\n/x set a=\\$hsDir b=\\\"c\\\\\\\\d\\\"\\n\"]"));
        assertTrue(decoded(block).contains(":local hsDir \"hotspot\"\n/x set a=$hsDir b=\"c\\\\d\"\n"));
    }

    private static String lineOf(String script, String marker) {
        for (String line : script.split("\n")) {
            if (line.contains(marker)) return line;
        }
        return "";
    }

    @Test
    void rejectsNonZtpTokens() {
        ScriptTemplateEngine engine = configured();
        String ordinary = io.jsonwebtoken.Jwts.builder().setId("other").signWith(
                io.jsonwebtoken.security.Keys.hmacShaKeyFor("TestOnlyJwtSigningSecretMustHaveAtLeastThirtyTwoCharacters".getBytes()),
                io.jsonwebtoken.SignatureAlgorithm.HS256).compact();
        assertThrows(IllegalArgumentException.class, () -> engine.parseBootstrapJwt(ordinary));
    }

    @Test
    void theUplinkIsDetectedBeforeAnythingIsChangedAndNeverCreated() {
        String script = configured().compile(parameters(true, true, null));

        int detect = script.indexOf("# 0. The uplink");
        assertTrue(detect >= 0 && detect < script.indexOf("/system identity set"), "detection runs before the first change");
        assertTrue(script.contains("/ip route find where dst-address=\"0.0.0.0/0\" && active && routing-table=\"main\""));
        assertFalse(script.contains("dhcp-client add"), "the uplink is never created or changed");
        assertFalse(script.contains("{{"));
        assertTrue(script.contains(":local wanExpected \"\""), "no port given: nothing to check against");
        // neither uplink nor downstream ports are bridged
        assertTrue(script.contains("[:find $wanKeep $portName]] = \"nil\" && [:typeof [:find $downKeep $portName]] = \"nil\""));
    }

    @Test
    void aGivenInternetPortIsACheckAndIsEscaped() {
        String script = configured().compile(parameters(true, true, null, "sfp-sfpplus1", List.of()));
        assertTrue(script.contains(":local wanExpected \"sfp-sfpplus1\""));
        assertTrue(script.contains("The office registered the internet port as"));

        String hostile = configured().compile(parameters(true, true, null, "x\"$y", List.of()));
        assertTrue(hostile.contains(":local wanExpected \"x\\\"\\$y\""));
    }

    @Test
    void downstreamPortsGetARoutedLinkOutsideTheBridge() {
        String script = configured().compile(parameters(true, true, null, null, List.of("ether7", "ether8")));

        assertTrue(script.contains(":local downKeep [:toarray \"ether7,ether8\"]"));
        // 10.8.16.7: index 16*256+7 = 4103; ether7 is slot 0, ether8 slot 1, a /30 each in 172.16.0.0/12
        assertTrue(script.contains("/ip address add address=172.17.0.113/30 interface=\"ether7\""));
        assertTrue(script.contains("/ip pool add name=\"ibs-down-ether7\" ranges=172.17.0.114-172.17.0.114"));
        assertTrue(script.contains("/ip dhcp-server network add address=172.17.0.112/30 gateway=172.17.0.113"));
        assertTrue(script.contains("/ip address add address=172.17.0.117/30 interface=\"ether8\""));
        assertTrue(script.contains("/interface list member add list=\"ibs-downlink\" interface=\"ether7\""));
        assertTrue(script.contains("downstream port ether8 does not exist on this router; skipped"));
        // the downstream router gets DHCP and DNS, and cannot reach customer ports
        assertTrue(script.contains("dst-port=67 in-interface-list=\"ibs-downlink\""));
        assertTrue(script.contains("in-interface-list=\"ibs-downlink\" out-interface=\"bridge-subscribers\" connection-state=new"));
        assertTrue(script.contains("was chosen to feed another router, but this router's own internet uses it"));
        // a downstream port's link is set up after the bridge that frees it
        assertTrue(script.indexOf("# 5b.") > script.indexOf("bridge port remove [find]"));
    }

    @Test
    void downstreamLinksNeverOverlapBetweenRouters() {
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (String vpn : List.of("10.8.16.7", "10.8.16.8", "10.8.17.7", "10.8.239.254", "10.8.255.255")) {
            for (int slot = 0; slot < 4; slot++) {
                long net = ScriptTemplateEngine.downlinkNetwork(vpn, slot);
                assertTrue(seen.add(net), "duplicate link network for " + vpn + " slot " + slot);
                assertTrue(net >= (172L << 24 | 16L << 16) && net + 3 <= (172L << 24 | 31L << 16 | 255L << 8 | 255L));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> ScriptTemplateEngine.downlinkNetwork("10.8.16.7", 4));
    }

    @Test
    void thePreflightChangesNothing() {
        String preflight = ScriptTemplateEngine.preflightCommand(List.of("ether7"));
        assertTrue(preflight.contains(":put (\"Internet: \""));
        assertTrue(preflight.contains("[:toarray \"ether7\"]"));
        for (String verb : List.of(" add ", " remove ", " set ", "/import", "/tool fetch")) {
            assertFalse(preflight.contains(verb), "preflight must not change anything: " + verb);
        }
    }
}
