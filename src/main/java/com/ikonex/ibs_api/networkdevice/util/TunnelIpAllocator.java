package com.ikonex.ibs_api.networkdevice.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gives every router its own WireGuard tunnel address.
 * <p>
 * {@code vpn_ip_allocation} is the one register of addresses in use (V2026100504). It
 * holds every address on a device or router row (database triggers), every address this
 * class has given out, and the peers found on the WireGuard interface. An address is
 * taken by inserting its row, so the primary key, not a read-then-write, is what stops
 * two routers from getting the same one.
 * </p>
 * New addresses come from a pool kept apart from the addresses assigned by hand
 * ({@code wireguard.tunnel.pool}). The pool is shared by all companies: an address says
 * nothing about who owns the router, so it survives a move to another company.
 */
@Component
public class TunnelIpAllocator {

    private static final Logger log = LoggerFactory.getLogger(TunnelIpAllocator.class);
    private static final java.util.regex.Pattern PEER_ADDRESS_ONLY =
            java.util.regex.Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    static final String BASE_PROPERTY = "wireguard.tunnel.base-ip";
    static final String POOL_PROPERTY = "wireguard.tunnel.pool";
    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern PEER_ADDRESS = Pattern.compile("^(\\d{1,3}(?:\\.\\d{1,3}){3})/32$");

    private final JdbcTemplate jdbc;
    private final long poolFirst;
    private final long poolLast;
    private final WireGuardInterface wireguardInterface;

    public TunnelIpAllocator(JdbcTemplate jdbc,
                             @Value("${" + BASE_PROPERTY + ":10.8.0.0/16}") String baseIp,
                             @Value("${" + POOL_PROPERTY + ":}") String pool,
                             WireGuardInterface wireguardInterface) {
        this.jdbc = jdbc;
        long[] network = parseNetwork(baseIp);
        long[] range = pool == null || pool.isBlank() ? defaultPool(network) : parsePool(pool, network);
        this.poolFirst = range[0];
        this.poolLast = range[1];
        this.wireguardInterface = wireguardInterface;
        log.info("[WireGuard] Tunnel address pool {} - {}", format(poolFirst), format(poolLast));
    }

    /**
     * The next free address of the pool, registered to {@code holder} before it is returned.
     * Inside a transaction the registration is undone with it, so an address is never lost
     * to a request that failed.
     */
    public String allocate(String holder) {
        recordServerPeers();
        Set<String> taken = new HashSet<>(jdbc.queryForList("SELECT address FROM vpn_ip_allocation", String.class));
        String label = holder == null ? null : holder.substring(0, Math.min(holder.length(), 150));
        for (long address = poolFirst; address <= poolLast; address++) {
            long host = address & 0xFF;
            if (host == 0 || host == 255) {
                continue;
            }
            String candidate = format(address);
            if (taken.contains(candidate)) {
                continue;
            }
            // 0 rows: another request took this address after the read above; try the next one
            if (jdbc.update("INSERT INTO vpn_ip_allocation (address, holder, source) VALUES (?, ?, 'ALLOCATED') "
                    + "ON CONFLICT (address) DO NOTHING", candidate, label) == 1) {
                return candidate;
            }
        }
        throw new IllegalStateException("WireGuard tunnel address pool " + format(poolFirst) + " - "
                + format(poolLast) + " is exhausted");
    }

    /**
     * Gives an address back to the pool when a router is retired or deleted. The address is
     * kept when a device or router record still carries it, so a live address is never
     * handed out twice.
     *
     * @return true when the address was freed
     */
    public boolean release(String address) {
        if (address == null || !PEER_ADDRESS_ONLY.matcher(address.trim()).matches()) {
            return false;
        }
        String value = address.trim();
        Integer holders = jdbc.queryForObject(
                "SELECT (SELECT count(*) FROM network_device WHERE vpn_ip = ? OR ip_address = ?) "
                        + "+ (SELECT count(*) FROM network_routers WHERE vpn_ip = ? OR ip_address = ?)",
                Integer.class, value, value, value, value);
        if (holders != null && holders > 0) {
            return false;
        }
        return jdbc.update("DELETE FROM vpn_ip_allocation WHERE address = ? AND source <> 'RESERVED'", value) == 1;
    }

    /**
     * Registers the peers of the WireGuard interface, so an address added on the server by
     * hand is never given out. Best effort: the register already holds every address the
     * database knows, so a failure here is logged and does not stop the allocation.
     */
    private void recordServerPeers() {
        try {
            for (Set<String> addresses : wireguardInterface.peers().values()) {
                for (String entry : addresses) {
                    Matcher single = PEER_ADDRESS.matcher(entry);
                    if (single.matches()) {
                        jdbc.update("INSERT INTO vpn_ip_allocation (address, holder, source) VALUES (?, ?, 'SERVER_PEER') "
                                + "ON CONFLICT (address) DO NOTHING",
                                format(toLong(single.group(1), "WireGuard peer address")), wireguardInterface.name() + " peer");
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.warn("[WireGuard] Could not read the peers of {}: {}", wireguardInterface.name(), ex.getMessage());
        }
    }

    /** {first address, last address} of {@code a.b.0.0/16}, {@code a.b.c.0/24}, or the older {@code a.b} / {@code a.b.c} prefix. */
    private static long[] parseNetwork(String baseIp) {
        String value = baseIp == null ? "" : baseIp.trim();
        String[] cidr = value.split("/");
        String[] octets = cidr[0].split("\\.");
        int prefix;
        if (cidr.length == 2 && octets.length == 4 && ("16".equals(cidr[1]) || "24".equals(cidr[1]))) {
            prefix = Integer.parseInt(cidr[1]);
        } else if (cidr.length == 1 && (octets.length == 2 || octets.length == 3)) {
            prefix = octets.length * 8;
        } else {
            throw new IllegalStateException("Invalid " + BASE_PROPERTY + "=" + baseIp + " (expected a /16 or /24 IPv4 network)");
        }
        StringBuilder padded = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            padded.append(i == 0 ? "" : ".").append(i < prefix / 8 && i < octets.length ? octets[i] : "0");
        }
        long first = toLong(padded.toString(), BASE_PROPERTY);
        return new long[]{first, first + (1L << (32 - prefix)) - 1};
    }

    /**
     * In a /16 the first sixteen and the last sixteen /24 blocks stay out of the pool: they hold
     * the controller, the routers addressed by hand and the staff peers. A /24 starts at .2.
     */
    private static long[] defaultPool(long[] network) {
        if (network[1] - network[0] == 0xFFFF) {
            return new long[]{network[0] + (16 << 8) + 1, network[0] + (239 << 8) + 254};
        }
        return new long[]{network[0] + 2, network[0] + 254};
    }

    private static long[] parsePool(String pool, long[] network) {
        String[] ends = pool.trim().split("\\s*-\\s*");
        if (ends.length != 2) {
            throw new IllegalStateException("Invalid " + POOL_PROPERTY + "=" + pool + " (expected first-last, e.g. 10.8.16.1-10.8.239.254)");
        }
        long first = toLong(ends[0], POOL_PROPERTY);
        long last = toLong(ends[1], POOL_PROPERTY);
        if (first > last || first <= network[0] || last >= network[1]) {
            throw new IllegalStateException("Invalid " + POOL_PROPERTY + "=" + pool + " (must lie inside "
                    + format(network[0]) + " - " + format(network[1]) + ")");
        }
        return new long[]{first, last};
    }

    private static long toLong(String ip, String property) {
        Matcher matcher = IPV4.matcher(ip == null ? "" : ip.trim());
        if (!matcher.matches()) {
            throw new IllegalStateException("Invalid IPv4 address in " + property + ": " + ip);
        }
        long value = 0;
        for (int i = 1; i <= 4; i++) {
            int octet = Integer.parseInt(matcher.group(i));
            if (octet > 255) {
                throw new IllegalStateException("Invalid IPv4 address in " + property + ": " + ip);
            }
            value = (value << 8) | octet;
        }
        return value;
    }

    private static String format(long address) {
        return ((address >> 24) & 0xFF) + "." + ((address >> 16) & 0xFF) + "." + ((address >> 8) & 0xFF) + "." + (address & 0xFF);
    }
}
