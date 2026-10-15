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
        return new ScriptTemplateEngine.ScriptParameters("edge-\"one", "ibs$api", "pass$word", "community",
                "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=", "10.8.16.7", "ether1", hotspot, pppoe,
                List.of("portal.example.test", "api.example.test"), loginPageUrl,
                "https://api.example.test/api/v1/provision/bootstrap/complete?token=abc", false);
    }

    @Test
    void issuesPurposeBoundToken() {
        ScriptTemplateEngine engine = configured();
        String token = engine.generateBootstrapJwt(5L, "company-a", "session-a", LocalDateTime.now().plusHours(1));
        Claims claims = engine.parseBootstrapJwt(token);
        assertEquals("ZTP_BOOTSTRAP", claims.get("purpose", String.class));
        assertEquals("session-a", claims.getId());
    }

    @Test
    void rendersTheFlatBridgeProfileWithEscapedValues() {
        String script = configured().compile(parameters(true, true,
                "https://api.example.test/api/v1/hotspot/branding/router/rid/login.html?sig=s"));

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
        // NAT and the firewall follow the uplink list, so a PPPoE dial-up on the WAN port is covered
        assertTrue(script.contains("/interface list member add list=\"ibs-wan\" interface=\"ether1\""));
        assertTrue(script.contains("action=masquerade out-interface-list=\"ibs-wan\""));
        assertTrue(script.contains("action=drop in-interface-list=\"ibs-wan\""));
        assertTrue(script.contains("dst-path=($hsDir . \"/login.html\")"));
        assertTrue(script.contains("bootstrap/complete?token=abc"));
    }

    @Test
    void everyRemovalIsGuarded() {
        String script = configured().compile(parameters(true, true, "https://api.example.test/login.html"));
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
    void rejectsNonZtpTokens() {
        ScriptTemplateEngine engine = configured();
        String ordinary = io.jsonwebtoken.Jwts.builder().setId("other").signWith(
                io.jsonwebtoken.security.Keys.hmacShaKeyFor("TestOnlyJwtSigningSecretMustHaveAtLeastThirtyTwoCharacters".getBytes()),
                io.jsonwebtoken.SignatureAlgorithm.HS256).compact();
        assertThrows(IllegalArgumentException.class, () -> engine.parseBootstrapJwt(ordinary));
    }
}
