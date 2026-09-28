package com.ikonex.ibs_api.network.ipam.util;

import java.util.Collection;
import java.util.HashSet;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * IPv4 CIDR arithmetic for IP pool capacity (BACKEND_API_CONCERNS #18).
 * <p>
 * Parsing is strict dotted-quad: no DNS lookups, no hostnames, no IPv6, no octal or
 * shorthand forms. A malformed pool subnet throws {@link IllegalArgumentException};
 * a malformed lease/session address is simply not counted.
 * <p>
 * Assignable addresses of a pool:
 * <ul>
 *   <li>prefix 0..30: every address except the network and broadcast addresses;</li>
 *   <li>/31: both addresses (RFC 3021 point-to-point, no network/broadcast);</li>
 *   <li>/32: the single address;</li>
 *   <li>minus the gateway, when a gateway is configured and is itself assignable.</li>
 * </ul>
 */
public final class CidrMath {

    private static final Pattern IPV4 = Pattern.compile(
            "^((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])$");
    private static final Pattern PREFIX = Pattern.compile("^(3[0-2]|[12]?[0-9])$");

    private CidrMath() {
    }

    /** A parsed IPv4 network. {@code network} has its host bits cleared. */
    public record Cidr(long network, int prefix) {

        public long size() {
            return 1L << (32 - prefix);
        }

        public long mask() {
            return prefix == 0 ? 0L : (0xFFFF_FFFFL << (32 - prefix)) & 0xFFFF_FFFFL;
        }

        public long broadcast() {
            return network + size() - 1;
        }

        public boolean contains(long ip) {
            return (ip & mask()) == network;
        }

        /** In the subnet and not the network/broadcast address (both usable on /31 and /32). */
        public boolean isHostAddress(long ip) {
            if (!contains(ip)) {
                return false;
            }
            return prefix >= 31 || (ip != network && ip != broadcast());
        }
    }

    public static Cidr parse(String cidr) {
        if (cidr == null) {
            throw new IllegalArgumentException("CIDR is null");
        }
        String[] parts = cidr.trim().split("/", -1);
        if (parts.length != 2 || !PREFIX.matcher(parts[1]).matches()) {
            throw new IllegalArgumentException("CIDR must be a.b.c.d/0-32: " + cidr);
        }
        int prefix = Integer.parseInt(parts[1]);
        long ip = parseIpv4(parts[0]).orElseThrow(() -> new IllegalArgumentException("Invalid IPv4 network: " + cidr));
        long mask = prefix == 0 ? 0L : (0xFFFF_FFFFL << (32 - prefix)) & 0xFFFF_FFFFL;
        return new Cidr(ip & mask, prefix);
    }

    /** Strict dotted-quad parse; accepts a trailing "/32" as written by some tools. Empty for anything else. */
    public static OptionalLong parseIpv4(String value) {
        if (value == null) {
            return OptionalLong.empty();
        }
        String v = value.trim();
        if (v.endsWith("/32")) {
            v = v.substring(0, v.length() - 3);
        }
        if (!IPV4.matcher(v).matches()) {
            return OptionalLong.empty();
        }
        long result = 0L;
        for (String octet : v.split("\\.")) {
            result = (result << 8) | Long.parseLong(octet);
        }
        return OptionalLong.of(result);
    }

    /**
     * Number of assignable addresses (see class doc). Capped at Integer.MAX_VALUE.
     *
     * @param gateway the pool gateway, or null; ignored when malformed or not assignable
     */
    public static int assignableCount(String cidr, String gateway) {
        Cidr c = parse(cidr);
        long count = c.prefix() >= 31 ? c.size() : c.size() - 2;
        OptionalLong gw = parseIpv4(stripPrefix(gateway));
        if (gw.isPresent() && c.isHostAddress(gw.getAsLong())) {
            count--;
        }
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, count));
    }

    /** True when {@code ipAddress} is inside {@code cidr}. Throws only for a malformed cidr. */
    public static boolean contains(String cidr, String ipAddress) {
        Cidr c = parse(cidr);
        OptionalLong ip = parseIpv4(ipAddress);
        return ip.isPresent() && c.contains(ip.getAsLong());
    }

    /**
     * Distinct addresses that occupy an assignable slot: inside the subnet, not the
     * network/broadcast address, not the gateway. Malformed addresses are skipped.
     */
    public static int countAssignableInUse(String cidr, String gateway, Collection<String> addresses) {
        Cidr c = parse(cidr);
        OptionalLong gw = parseIpv4(stripPrefix(gateway));
        Set<Long> seen = new HashSet<>();
        for (String address : addresses) {
            OptionalLong ip = parseIpv4(address);
            if (ip.isEmpty() || !c.isHostAddress(ip.getAsLong())) {
                continue;
            }
            if (gw.isPresent() && gw.getAsLong() == ip.getAsLong()) {
                continue;
            }
            seen.add(ip.getAsLong());
        }
        return seen.size();
    }

    private static String stripPrefix(String inet) {
        if (inet == null) {
            return null;
        }
        int slash = inet.indexOf('/');
        return slash < 0 ? inet : inet.substring(0, slash);
    }
}
