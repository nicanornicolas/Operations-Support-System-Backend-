package com.ikonex.ibs_api.networkdevice.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * The server's WireGuard interface ({@code wireguard.interface}, wg0 in production), the
 * only place that runs {@code wg}.
 * <p>
 * The interface also carries peers that were added by hand and are in production use, so
 * every change here follows one rule: a peer that already exists is never modified. A new
 * peer is added only when neither its key nor its address is on the interface; anything
 * else is refused and left for a person to resolve. The WireGuard configuration file is
 * never written: peers added here are kept in the database and put back at startup
 * ({@code WireGuardService.restoreManagedPeers}).
 * </p>
 */
@Component
public class WireGuardInterface {

    private static final Logger log = LoggerFactory.getLogger(WireGuardInterface.class);

    private static final Pattern INTERFACE_NAME = Pattern.compile("^[A-Za-z0-9_.-]{1,15}$");
    private static final Pattern PUBLIC_KEY = Pattern.compile("^[A-Za-z0-9+/]{43}=$");
    private static final Pattern TUNNEL_IP = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final int TIMEOUT_SECONDS = 5;

    private final String name;
    private final boolean mockMode;

    public WireGuardInterface(@Value("${wireguard.interface:wg0}") String name,
                              @Value("${wireguard.mock:true}") boolean mockMode) {
        if (name == null || !INTERFACE_NAME.matcher(name.trim()).matches()) {
            throw new IllegalStateException("Invalid wireguard.interface=" + name);
        }
        this.name = name.trim();
        this.mockMode = mockMode;
        log.info("[WireGuard] interface={} mock={}", this.name, mockMode);
    }

    public String name() {
        return name;
    }

    public boolean isMock() {
        return mockMode;
    }

    /** Every peer of the interface: public key to its allowed addresses, as {@code wg} prints them. */
    public Map<String, Set<String>> peers() {
        if (mockMode) {
            return Map.of();
        }
        return parsePeers(run("show", name, "allowed-ips"));
    }

    /** The interface's own public key, the one every router must be given. Null in mock mode. */
    public String publicKey() {
        if (mockMode) {
            return null;
        }
        return run("show", name, "public-key").trim();
    }

    /**
     * Adds a peer with one tunnel address. A peer already present with exactly this address
     * is left as it is. Refused when the key is present with other addresses, or when
     * another peer holds the address: in both cases {@code wg set} would silently take
     * traffic away from a peer that is in use.
     */
    public void addPeer(String publicKey, String tunnelIp) {
        if (mockMode) {
            log.info("[WireGuard][MOCK] Would add peer {} -> {}", publicKey, tunnelIp);
            return;
        }
        requireKey(publicKey);
        if (tunnelIp == null || !TUNNEL_IP.matcher(tunnelIp).matches()) {
            throw new IllegalArgumentException("Invalid tunnel IP format");
        }
        String address = tunnelIp + "/32";
        Map<String, Set<String>> peers = peers();
        Set<String> own = peers.get(publicKey);
        if (own != null) {
            if (own.equals(Set.of(address))) {
                return;
            }
            throw new IllegalStateException("WireGuard peer " + publicKey + " already exists on " + name
                    + " with " + own + "; it was not changed to " + address);
        }
        for (Map.Entry<String, Set<String>> other : peers.entrySet()) {
            if (other.getValue().contains(address)) {
                throw new IllegalStateException("Tunnel address " + address + " is already held by peer "
                        + other.getKey() + " on " + name + "; peer " + publicKey + " was not added");
            }
        }
        run("set", name, "peer", publicKey, "allowed-ips", address);
        log.info("[WireGuard] Added peer {} -> {} on {}", publicKey, address, name);
    }

    public void removePeer(String publicKey) {
        if (mockMode) {
            log.info("[WireGuard][MOCK] Would remove peer {}", publicKey);
            return;
        }
        requireKey(publicKey);
        run("set", name, "peer", publicKey, "remove");
        log.info("[WireGuard] Removed peer {} from {}", publicKey, name);
    }

    /** Parses {@code wg show <interface> allowed-ips}: one peer per line, key then its addresses. */
    static Map<String, Set<String>> parsePeers(String output) {
        Map<String, Set<String>> peers = new LinkedHashMap<>();
        for (String line : (output == null ? "" : output).split("\\R")) {
            String[] parts = line.trim().split("\\s+");
            if (!PUBLIC_KEY.matcher(parts[0]).matches()) {
                continue;
            }
            Set<String> addresses = new LinkedHashSet<>();
            for (int i = 1; i < parts.length; i++) {
                if (!"(none)".equals(parts[i])) {
                    addresses.add(parts[i]);
                }
            }
            peers.put(parts[0], addresses);
        }
        return peers;
    }

    private static void requireKey(String publicKey) {
        if (publicKey == null || !PUBLIC_KEY.matcher(publicKey).matches()) {
            throw new IllegalArgumentException("Invalid WireGuard public key format");
        }
    }

    /** Runs {@code wg} with these arguments and returns its output; fails on a non-zero exit. */
    String run(String... arguments) {
        String[] command = new String[arguments.length + 1];
        command[0] = "wg";
        System.arraycopy(arguments, 0, command, 1, arguments.length);
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("wg " + arguments[0] + " " + name + " timed out");
            }
            if (process.exitValue() != 0) {
                throw new IllegalStateException("wg " + arguments[0] + " " + name + " failed: " + output.trim());
            }
            return output;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("wg " + arguments[0] + " " + name + " was interrupted", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("wg " + arguments[0] + " " + name + " could not run: " + ex.getMessage(), ex);
        }
    }
}
