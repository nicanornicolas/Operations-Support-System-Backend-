package com.ikonex.ibs_api.network.lanwatch;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rules checked on values read from ADRINOLD-WESTLANDS on 2026-10-13. */
class LanScanAnalyserTest {

    private static final Map<String, String> VENDORS =
            LanScanAnalyser.parseVendors("04:95:E6=Tenda,08:40:F3=Tenda,B4:0F:3B=Tenda,C8:3A:35=Tenda");

    private static final List<Map<String, String>> HOTSPOT = List.of(Map.of("name", "hotspot1", "interface", "bridge-subscribers"));
    private static final List<Map<String, String>> ADDRESSES = List.of(
            Map.of("address", "10.50.50.1/24", "interface", "bridge-subscribers"),
            Map.of("address", "192.168.1.34/24", "interface", "ether1"));

    private static LanScanAnalyser.Result analyse(List<Map<String, String>> hosts, List<Map<String, String>> bridge,
                                                  List<Map<String, String>> alerts, List<Map<String, String>> ppp) {
        return analyse(hosts, bridge, alerts, ppp, List.of());
    }

    private static LanScanAnalyser.Result analyse(List<Map<String, String>> hosts, List<Map<String, String>> bridge,
                                                  List<Map<String, String>> alerts, List<Map<String, String>> ppp,
                                                  List<Map<String, String>> signedIn) {
        return LanScanAnalyser.analyse(new LanScanAnalyser.RouterReplies(HOTSPOT, ADDRESSES, hosts, bridge, alerts, ppp, signedIn), VENDORS);
    }

    @Test
    void devicesOutsideTheHotspotNetworkAreForeign() {
        LanScanAnalyser.Result result = analyse(List.of(
                Map.of("address", "10.50.50.48", "to-address", "10.50.50.48", "mac-address", "7A:BB:E8:30:74:34"),
                Map.of("address", "192.168.0.102", "to-address", "10.50.50.12", "mac-address", "F0:67:28:93:E1:47"),
                Map.of("address", "169.254.165.43", "to-address", "10.50.50.13", "mac-address", "F4:B1:9C:F7:F8:E8"),
                Map.of("address", "192.168.1.40", "to-address", "10.50.50.14", "mac-address", "AA:AA:AA:AA:AA:01")),
                List.of(), List.of(), List.of());
        assertEquals(4, result.hotspotHosts());
        // 192.168.1.x is the router's uplink network, not the hotspot's: still foreign here
        assertEquals(3, result.foreignHosts());
    }

    @Test
    void theRoutersAlertNamesUnauthorisedDhcpServersButNeverTheRouterItself() {
        LanScanAnalyser.Result result = analyse(List.of(), List.of(), List.of(Map.of(
                "interface", "bridge-subscribers", "valid-server", "F4:1E:57:FD:67:7D",
                "unknown-server", "04:95:E6:0A:07:D0,b4:0f:3b:91:aa:30,F4:1E:57:FD:67:7D,E8:65:D4:8C:C9:10")),
                List.of());
        assertEquals(3, result.rogueDhcpServers().size());
        assertFalse(result.rogueDhcpServers().contains("F4:1E:57:FD:67:7D"));
        assertTrue(result.rogueDhcpServers().contains("B4:0F:3B:91:AA:30"));
        // a DHCP server is registered as equipment even when its maker is not on the list
        assertTrue(result.accessPoints().stream().anyMatch(d -> d.mac().equals("E8:65:D4:8C:C9:10") && d.dhcpServer()));
    }

    @Test
    void anAlertOnAnotherInterfaceIsNotOurs() {
        LanScanAnalyser.Result result = analyse(List.of(), List.of(), List.of(Map.of(
                "interface", "ether1", "valid-server", "74:24:9F:B9:77:D8", "unknown-server", "04:95:E6:0A:07:D0")), List.of());
        assertTrue(result.rogueDhcpServers().isEmpty());
    }

    @Test
    void accessPointsAreMakersEquipmentBehindTheHotspotBridge() {
        LanScanAnalyser.Result result = analyse(List.of(), List.of(
                Map.of("mac-address", "04:95:E6:00:31:48", "bridge", "bridge-subscribers", "on-interface", "ether2", "local", "false"),
                Map.of("mac-address", "08:40:F3:1C:E5:88", "bridge", "bridge-subscribers", "on-interface", "ether2", "local", "false"),
                // a phone
                Map.of("mac-address", "0E:BE:77:FF:B7:3C", "bridge", "bridge-subscribers", "on-interface", "ether2", "local", "false"),
                // the router's own port
                Map.of("mac-address", "F4:1E:57:FD:67:7D", "bridge", "bridge-subscribers", "on-interface", "bridge-subscribers", "local", "true"),
                // a PPPoE customer's own Tenda
                Map.of("mac-address", "B4:0F:3B:E1:DE:77", "bridge", "bridge-subscribers", "on-interface", "ether3", "local", "false"),
                // same maker on a bridge that is not the hotspot's
                Map.of("mac-address", "04:95:E6:11:11:11", "bridge", "bridge-office", "on-interface", "ether9", "local", "false")),
                List.of(), List.of(Map.of("name", "brianitta", "caller-id", "B4:0F:3B:E1:DE:77")));
        assertEquals(List.of("04:95:E6:00:31:48", "08:40:F3:1C:E5:88"),
                result.accessPoints().stream().map(LanScanAnalyser.SeenDevice::mac).toList());
        assertEquals("Tenda", result.accessPoints().get(0).vendor());
        assertEquals("ether2", result.accessPoints().get(0).onInterface());
    }

    @Test
    void aRouterWithoutHotspotAddressesFallsBackToTheTranslationMark() {
        LanScanAnalyser.Result result = LanScanAnalyser.analyse(new LanScanAnalyser.RouterReplies(HOTSPOT, List.of(), List.of(
                Map.of("address", "10.50.50.48", "to-address", "10.50.50.48"),
                Map.of("address", "192.168.0.110", "to-address", "10.50.50.20")), List.of(), List.of(), List.of(), List.of()), VENDORS);
        assertEquals(1, result.foreignHosts());
    }

    @Test
    void macAddressesAreNormalisedAndJunkIsRejected() {
        assertEquals("B4:0F:3B:91:AA:30", LanScanAnalyser.normaliseMac(" b4-0f-3b-91-aa-30 "));
        assertNull(LanScanAnalyser.normaliseMac("192.168.0.1"));
        assertNull(LanScanAnalyser.normaliseMac(null));
        assertEquals(2, LanScanAnalyser.parseVendors("04:95:E6=Tenda, nonsense, 50-0f-f5").size());
    }

    @Test
    void equipmentShowingItsOwnAddressIsNotACustomerOnAWrongAddress() {
        // ADRINOLD-WESTLANDS, 2026-10-14: every "foreign" host was a Tenda showing its own 192.168.0.1
        LanScanAnalyser.Result result = analyse(List.of(
                Map.of("address", "10.50.50.48", "mac-address", "7A:BB:E8:30:74:34"),
                Map.of("address", "192.168.0.1", "to-address", "10.50.50.23", "mac-address", "E8:65:D4:00:E2:80"),
                Map.of("address", "192.168.0.1", "to-address", "10.50.50.31", "mac-address", "08:40:F3:00:FE:88"),
                Map.of("address", "192.168.0.102", "to-address", "10.50.50.40", "mac-address", "F0:67:28:93:E1:47")),
                List.of(Map.of("mac-address", "08:40:F3:00:FE:88", "bridge", "bridge-subscribers", "on-interface", "ether2", "local", "false")),
                List.of(Map.of("interface", "bridge-subscribers", "valid-server", "F4:1E:57:FD:67:7D",
                        "unknown-server", "E8:65:D4:00:E2:80")),
                List.of());
        assertEquals(2, result.hotspotHosts(), "the two Tendas are equipment, not customers");
        assertEquals(1, result.foreignHosts(), "only the phone holding 192.168.0.102 is a customer on a wrong address");
    }

    @Test
    void aTendaSignedInAsACustomerIsNotOneOfOurAccessPoints() {
        // BEESMART C - WESTLANDS, 2026-10-14: a Tenda in router mode paid and signed in like a phone
        LanScanAnalyser.Result result = analyse(List.of(),
                List.of(Map.of("mac-address", "E8:65:D4:8C:C8:48", "bridge", "bridge-subscribers", "on-interface", "ether2", "local", "false"),
                        Map.of("mac-address", "04:95:E6:00:31:48", "bridge", "bridge-subscribers", "on-interface", "ether2", "local", "false")),
                List.of(), List.of(), List.of(Map.of("user", "1E165395", "mac-address", "E8:65:D4:8C:C8:48")));
        assertEquals(List.of("04:95:E6:00:31:48"), result.accessPoints().stream().map(LanScanAnalyser.SeenDevice::mac).toList());
        assertTrue(result.signedInMacs().contains("E8:65:D4:8C:C8:48"));
    }

    @Test
    void aSignedInDeviceThatHandsOutAddressesIsStillReported() {
        LanScanAnalyser.Result result = analyse(List.of(),
                List.of(Map.of("mac-address", "E8:65:D4:8C:C8:48", "bridge", "bridge-subscribers", "on-interface", "ether2", "local", "false")),
                List.of(Map.of("interface", "bridge-subscribers", "valid-server", "F4:1E:57:FD:67:7D", "unknown-server", "E8:65:D4:8C:C8:48")),
                List.of(), List.of(Map.of("mac-address", "E8:65:D4:8C:C8:48")));
        assertTrue(result.accessPoints().stream().anyMatch(d -> d.mac().equals("E8:65:D4:8C:C8:48") && d.dhcpServer()));
    }
}
