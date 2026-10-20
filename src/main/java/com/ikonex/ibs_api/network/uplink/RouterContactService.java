package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.networkdevice.util.WireGuardInterface;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.service.RouterApiLoginResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Puts together {@link RouterContact} for one router. Reads stored checks only, plus the server's
 * WireGuard peers ({@code wg show dump}, a local command); nothing is read from the router.
 */
@Slf4j
@Service
public class RouterContactService {

    private final UplinkStore uplinkStore;
    private final RouterContactStore store;
    private final WireGuardInterface wireGuard;
    private final Clock clock;

    @Autowired
    public RouterContactService(UplinkStore uplinkStore, RouterContactStore store, WireGuardInterface wireGuard) {
        this(uplinkStore, store, wireGuard, Clock.systemUTC());
    }

    RouterContactService(UplinkStore uplinkStore, RouterContactStore store, WireGuardInterface wireGuard, Clock clock) {
        this.uplinkStore = uplinkStore;
        this.store = store;
        this.wireGuard = wireGuard;
        this.clock = clock;
    }

    /** The caller has already checked that the user may see this router. */
    public RouterContact contact(NetworkRouter router) {
        Instant now = clock.instant();
        long id = router.getIdxno();
        String tunnelIp = RouterApiLoginResolver.connectHost(router);

        List<UplinkStore.Check> latestRows = uplinkStore.latest(null, id);
        UplinkStore.Check latest = latestRows.isEmpty() ? null : latestRows.get(0);
        RouterContactStore.Signals signals = store.signals(id);
        RouterContactStore.Device device = store.device(id);

        WireGuardInterface.PeerStatus peer = null;
        Boolean serverHasTunnel = null;
        Map<String, WireGuardInterface.PeerStatus> peers = readPeers();
        if (peers != null && tunnelIp != null) {
            peer = peers.get(tunnelIp);
            serverHasTunnel = peer != null;
        }

        // the server's live view is newer than the last stored check
        Instant lastTunnelAt = latest(signals.lastTunnelAt(), peer == null ? null : peer.latestHandshake());
        String publicIp = peer != null && peer.endpointIp() != null ? peer.endpointIp()
                : latest == null ? null : latest.publicIp();
        String provider = latest != null && publicIp != null && publicIp.equals(latest.publicIp()) ? latest.provider() : null;

        RouterContactStore.Address previous = publicIp == null ? null : store.previousAddress(id, publicIp);
        Instant publicIpSince = publicIp == null ? null
                : store.addressSince(id, publicIp, previous == null ? null : previous.at());

        String status = latest == null ? null : latest.status();
        boolean inContact = "UP".equals(status) || "DEGRADED".equals(status);
        Instant contactLostAt = latest == null || inContact || (signals.lastGoodAt() == null)
                ? null : store.firstCheckAfter(id, signals.lastGoodAt());

        Boolean serverKeyMatches = peer == null || device == null || !device.hasKey()
                ? null : peer.publicKey().equals(device.key());

        RouterContact contact = new RouterContact(id, router.getName(), tunnelIp, latest, signals.historyFrom(),
                lastTunnelAt, signals.lastSignInReportAt(), signals.lastLoginAt(), contactLostAt,
                publicIp, provider, publicIpSince,
                previous == null ? null : previous.ip(), previous == null ? null : previous.provider(),
                previous == null ? null : previous.at(),
                serverHasTunnel, serverKeyMatches,
                device != null && device.commands() > 0, device == null ? null : device.hasKey(),
                device == null ? 0 : device.completedCommands(), device == null ? null : device.lastCommand(), List.of());
        return contact.withFindings(now);
    }

    /** Null when the peers cannot be read (mock mode on a developer's machine, or a failure). */
    private Map<String, WireGuardInterface.PeerStatus> readPeers() {
        if (wireGuard.isMock()) return null;
        try {
            return wireGuard.peerStatus();
        } catch (RuntimeException e) {
            log.warn("[CONTACT] WireGuard peers not readable: {}", e.getMessage());
            return null;
        }
    }

    private static Instant latest(Instant a, Instant b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }
}
