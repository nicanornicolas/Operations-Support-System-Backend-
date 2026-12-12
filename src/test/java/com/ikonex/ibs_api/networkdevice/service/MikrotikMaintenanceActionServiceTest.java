package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Phase 1C — DIAGNOSE must return a populated structured {@code details} map
 * built from real RouterOS responses, not placeholder telemetry.
 */
class MikrotikMaintenanceActionServiceTest {

    @Test
    void diagnoseReturnsPopulatedDetailsMap() {
        MikrotikClient client = mock(MikrotikClient.class);
        when(client.executeCommand("/system/resource/print"))
                .thenReturn(List.of(sentence("!re", "cpu-load", "12", "uptime", "1d 04:22:15")));
        when(client.executeCommand("/system/health/print"))
                .thenReturn(List.of(sentence("!re", "temperature", "48")));
        when(client.executeCommand("/ping", "=address=8.8.8.8", "=count=3"))
                .thenReturn(List.of(sentence("!re", "packet-loss", "0%", "avg-rtt", "23ms")));
        when(client.executeCommand("/radius/print"))
                .thenReturn(List.of(sentence("!re", "address", "10.8.0.1", "service", "hotspot,ppp", "status", "")));

        MikrotikMaintenanceActionService service = new MikrotikMaintenanceActionService(client);
        Map<String, Object> details = service.diagnose();

        assertNotNull(details.get("cpuLoad"));
        assertEquals("12", details.get("cpuLoad"));
        assertEquals("1d 04:22:15", details.get("uptime"));
        assertEquals("48", details.get("temperature"));
        assertEquals("23ms", details.get("wanPingLatency"));
        assertEquals("0%", details.get("packetLoss"));
        assertEquals("OK", details.get("status"));
        assertEquals("10.8.0.1(hotspot,ppp)", details.get("radiusStatus"));
    }

    @Test
    void diagnoseReportsDegradedWhenPingCannotReachWan() {
        MikrotikClient client = mock(MikrotikClient.class);
        when(client.executeCommand("/system/resource/print"))
                .thenReturn(List.of(sentence("!re", "cpu-load", "3", "uptime", "5d 02:11:09")));
        when(client.executeCommand("/system/health/print")).thenReturn(List.of());
        when(client.executeCommand("/ping", "=address=8.8.8.8", "=count=3"))
                .thenReturn(List.of(sentence("!re", "packet-loss", "33%", "avg-rtt", "120ms")));
        when(client.executeCommand("/radius/print")).thenReturn(List.of());

        MikrotikMaintenanceActionService service = new MikrotikMaintenanceActionService(client);
        Map<String, Object> details = service.diagnose();

        assertEquals("33%", details.get("packetLoss"));
        assertEquals("DEGRADED", details.get("status"));
        assertEquals("NOT_CONFIGURED", details.get("radiusStatus"));
    }

    @Test
    void syncHotspotFilesRequiresBrandingBaseUrl() {
        MikrotikClient client = mock(MikrotikClient.class);
        MikrotikMaintenanceActionService service = new MikrotikMaintenanceActionService(client);

        RuntimeException ex = org.junit.jupiter.api.Assertions.assertThrows(
                RuntimeException.class, () -> service.syncHotspotFiles("BDK"));
        assertTrue(ex.getMessage().contains("branding base URL"));
    }

    private static Map<String, String> sentence(String type, String... attributes) {
        java.util.Map<String, String> sentence = new java.util.LinkedHashMap<>();
        sentence.put("type", type);
        for (int i = 0; i + 1 < attributes.length; i += 2) {
            sentence.put(attributes[i], attributes[i + 1]);
        }
        return sentence;
    }

    @Test
    void reprovisionKeepsTheWebServiceOpenForTheHotspotRedirect() {
        MikrotikClient client = mock(MikrotikClient.class);
        MikrotikMaintenanceActionService service = new MikrotikMaintenanceActionService(client);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "radiusSecret", "secret");
        org.springframework.test.util.ReflectionTestUtils.setField(service, "tunnelCidr", "10.8.0.0/16");
        org.springframework.test.util.ReflectionTestUtils.setField(service, "controllerTunnelIp", "10.8.0.1");
        java.util.List<String> scripts = new java.util.ArrayList<>();
        when(client.executeCommand(org.mockito.ArgumentMatchers.eq("/system/script/add"),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> {
                    scripts.add(call.getArgument(2));
                    return List.of();
                });

        service.reprovision();

        assertEquals(1, scripts.size());
        String script = scripts.get(0);
        org.junit.jupiter.api.Assertions.assertTrue(script.contains("/ip service set www address=\"\" disabled=no"));
        org.junit.jupiter.api.Assertions.assertTrue(script.contains("/ip service set api address=\"10.8.0.0/16\" disabled=no"));
        org.junit.jupiter.api.Assertions.assertTrue(script.contains("/ip service set winbox address=\"10.8.0.0/16\" disabled=no"));
        org.junit.jupiter.api.Assertions.assertFalse(script.contains("null"));
    }
}
