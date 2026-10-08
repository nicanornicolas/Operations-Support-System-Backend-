package com.ikonex.ibs_api.networkdevice.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WireGuardInterfaceTest {

    private static final String LIVE = "m7CAqELrV0brdd0bCFLO1HxdbY4yTRG7HUMqVP8grXA=";
    private static final String NEW = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String PEERS = LIVE + "\t10.8.1.11/32\n"
            + "wvKZmNmPMxojm5tcJGbqexIELNCooiRQdDBu+Y1AkDE=\t10.8.250.1/32 10.8.250.2/32\n"
            + "zcsZ1nHppV4JbGJ67vlk6Hke9kJV0o8SMGkMZaihYnM=\t(none)\n";

    /** Records the {@code wg set} calls instead of running them; {@code wg show} answers with PEERS. */
    private static final class Recording extends WireGuardInterface {
        final List<String> changes = new ArrayList<>();

        Recording() {
            super("wg0", false);
        }

        @Override
        String run(String... arguments) {
            if ("show".equals(arguments[0])) {
                return "public-key".equals(arguments[2]) ? "1flmc2cbZhkdXm3YrUgzteO4Amf7HAu3WZruCWLsiV4=\n" : PEERS;
            }
            changes.add(String.join(" ", arguments));
            return "";
        }
    }

    @Test
    void readsEveryPeerWithItsAddresses() {
        Map<String, Set<String>> peers = WireGuardInterface.parsePeers(PEERS);

        assertEquals(3, peers.size());
        assertEquals(Set.of("10.8.1.11/32"), peers.get(LIVE));
        assertEquals(Set.of("10.8.250.1/32", "10.8.250.2/32"), peers.get("wvKZmNmPMxojm5tcJGbqexIELNCooiRQdDBu+Y1AkDE="));
        assertTrue(peers.get("zcsZ1nHppV4JbGJ67vlk6Hke9kJV0o8SMGkMZaihYnM=").isEmpty());
    }

    @Test
    void readsTheInterfacesOwnPublicKey() {
        assertEquals("1flmc2cbZhkdXm3YrUgzteO4Amf7HAu3WZruCWLsiV4=", new Recording().publicKey());
        assertEquals(null, new WireGuardInterface("wg0", true).publicKey());
    }

    @Test
    void addsANewPeerWithOneAddressAndNoEndpoint() {
        Recording wireguard = new Recording();

        wireguard.addPeer(NEW, "10.8.16.1");

        assertEquals(List.of("set wg0 peer " + NEW + " allowed-ips 10.8.16.1/32"), wireguard.changes);
    }

    @Test
    void aPeerAlreadyInPlaceIsLeftAlone() {
        Recording wireguard = new Recording();

        wireguard.addPeer(LIVE, "10.8.1.11");

        assertTrue(wireguard.changes.isEmpty());
    }

    @Test
    void anExistingPeerIsNeverMovedToAnotherAddress() {
        Recording wireguard = new Recording();

        assertThrows(IllegalStateException.class, () -> wireguard.addPeer(LIVE, "10.8.16.1"));
        assertTrue(wireguard.changes.isEmpty());
    }

    @Test
    void anAddressInUseIsNeverTakenFromItsPeer() {
        Recording wireguard = new Recording();

        assertThrows(IllegalStateException.class, () -> wireguard.addPeer(NEW, "10.8.1.11"));
        assertThrows(IllegalStateException.class, () -> wireguard.addPeer(NEW, "10.8.250.2"));
        assertTrue(wireguard.changes.isEmpty());
    }

    @Test
    void malformedInputNeverReachesTheCommand() {
        Recording wireguard = new Recording();

        assertThrows(IllegalArgumentException.class, () -> wireguard.addPeer("not-a-key", "10.8.16.1"));
        assertThrows(IllegalArgumentException.class, () -> wireguard.addPeer(NEW, "10.8.16.1; reboot"));
        assertThrows(IllegalArgumentException.class, () -> wireguard.removePeer("x remove"));
        assertThrows(IllegalStateException.class, () -> new WireGuardInterface("wg0; rm", true));
        assertTrue(wireguard.changes.isEmpty());
    }
}
