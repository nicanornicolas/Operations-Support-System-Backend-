package com.ikonex.ibs_api.network.lanwatch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns what a MikroTik reports about its customer network into the three things we watch.
 * Pure: no router and no database, so the rules can be tested on recorded router output.
 * <ul>
 *   <li><b>Foreign hosts</b>: customer devices on the hotspot holding an address the router
 *       did not give out (not inside any network configured on the hotspot's interface). They
 *       got it from someone else's DHCP server, or carry it over from another network.
 *       Equipment (access points, DHCP servers) is not counted: on ADRINOLD-WESTLANDS on
 *       2026-10-14 every "foreign" host turned out to be a Tenda showing its own 192.168.0.1,
 *       not a customer.</li>
 *   <li><b>Rogue DHCP servers</b>: devices the router's DHCP alert caught answering as a
 *       DHCP server. Only the router may do that on the customer network.</li>
 *   <li><b>Access points</b>: devices behind the hotspot's bridge whose MAC address belongs
 *       to an access-point maker, plus every rogue DHCP server (whatever it is, it is
 *       equipment, not a phone). Customers' own routers are left out: those holding a PPPoE
 *       session, and those signed in to the hotspot (a Tenda in router mode signs in as one
 *       customer).</li>
 * </ul>
 */
public final class LanScanAnalyser {

    private LanScanAnalyser() {
    }

    /** Raw RouterOS replies (API attribute names), record sentences only. */
    public record RouterReplies(
            List<Map<String, String>> hotspots,
            List<Map<String, String>> addresses,
            List<Map<String, String>> hotspotHosts,
            List<Map<String, String>> bridgeHosts,
            List<Map<String, String>> dhcpAlerts,
            List<Map<String, String>> pppActive,
            List<Map<String, String>> hotspotActive) {
    }

    public record SeenDevice(String mac, String vendor, String onInterface, boolean dhcpServer) {
    }

    /**
     * @param hotspotHosts   customer devices seen on the hotspot (equipment left out)
     * @param foreignHosts   of those, devices holding an address the router did not give out
     * @param signedInMacs   devices signed in to the hotspot: customers, never access points
     */
    public record Result(Set<String> hotspotInterfaces, int hotspotHosts, int foreignHosts,
                         Set<String> rogueDhcpServers, List<SeenDevice> accessPoints, Set<String> signedInMacs) {
    }

    public static Result analyse(RouterReplies replies, Map<String, String> vendorByPrefix) {
        Set<String> interfaces = new LinkedHashSet<>();
        for (Map<String, String> hotspot : replies.hotspots()) {
            String name = hotspot.get("interface");
            if (name != null && !name.isBlank() && !"true".equals(hotspot.get("disabled"))) {
                interfaces.add(name);
            }
        }

        List<long[]> networks = new ArrayList<>();
        for (Map<String, String> address : replies.addresses()) {
            if (interfaces.contains(address.get("interface"))) {
                long[] range = cidrRange(address.get("address"));
                if (range != null) {
                    networks.add(range);
                }
            }
        }

        Set<String> rogue = new LinkedHashSet<>();
        for (Map<String, String> alert : replies.dhcpAlerts()) {
            if (!interfaces.contains(alert.get("interface"))) {
                continue;
            }
            String valid = normaliseMac(alert.get("valid-server"));
            String unknown = alert.get("unknown-server");
            if (unknown == null) {
                continue;
            }
            for (String part : unknown.split(",")) {
                String mac = normaliseMac(part);
                if (mac != null && !mac.equals(valid)) {
                    rogue.add(mac);
                }
            }
        }

        Set<String> pppoeCustomerRouters = new LinkedHashSet<>();
        for (Map<String, String> session : replies.pppActive()) {
            String mac = normaliseMac(session.get("caller-id"));
            if (mac != null) {
                pppoeCustomerRouters.add(mac);
            }
        }

        Set<String> signedIn = new LinkedHashSet<>();
        for (Map<String, String> session : replies.hotspotActive()) {
            String mac = normaliseMac(session.get("mac-address"));
            if (mac != null) {
                signedIn.add(mac);
            }
        }

        Map<String, SeenDevice> accessPoints = new LinkedHashMap<>();
        for (Map<String, String> host : replies.bridgeHosts()) {
            String mac = normaliseMac(host.get("mac-address"));
            if (mac == null || "true".equals(host.get("local")) || !interfaces.contains(host.get("bridge"))
                    || pppoeCustomerRouters.contains(mac) || (signedIn.contains(mac) && !rogue.contains(mac))) {
                continue;
            }
            String vendor = vendorOf(mac, vendorByPrefix);
            if (vendor != null || rogue.contains(mac)) {
                accessPoints.put(mac, new SeenDevice(mac, vendor, host.get("on-interface"), rogue.contains(mac)));
            }
        }
        // a DHCP server that the bridge table no longer lists is still equipment on the network
        for (String mac : rogue) {
            accessPoints.putIfAbsent(mac, new SeenDevice(mac, vendorOf(mac, vendorByPrefix), null, true));
        }

        // customer counts leave equipment out: an access point showing its own LAN address is not
        // a customer stuck on a wrong one
        Set<String> equipment = new LinkedHashSet<>(rogue);
        equipment.addAll(accessPoints.keySet());
        int hosts = 0;
        int foreign = 0;
        for (Map<String, String> host : replies.hotspotHosts()) {
            if (equipment.contains(normaliseMac(host.get("mac-address")))) {
                continue;
            }
            hosts++;
            if (isForeign(host, networks)) {
                foreign++;
            }
        }

        return new Result(interfaces, hosts, foreign, rogue, List.copyOf(accessPoints.values()), signedIn);
    }

    private static boolean isForeign(Map<String, String> host, List<long[]> networks) {
        Long address = ipv4(host.get("address"));
        if (address == null) {
            return false;
        }
        if (networks.isEmpty()) {
            // no network known for the interface: fall back to the router's own translation mark
            String translated = host.get("to-address");
            return translated != null && !translated.isBlank() && !translated.equals(host.get("address"));
        }
        for (long[] network : networks) {
            if (address >= network[0] && address <= network[1]) {
                return false;
            }
        }
        return true;
    }

    /** AA:BB:CC:DD:EE:FF, or null when the text is not a MAC address. */
    public static String normaliseMac(String value) {
        if (value == null) {
            return null;
        }
        String mac = value.trim().toUpperCase(Locale.ROOT).replace('-', ':');
        return mac.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}") ? mac : null;
    }

    static String vendorOf(String mac, Map<String, String> vendorByPrefix) {
        return mac == null || mac.length() < 8 ? null : vendorByPrefix.get(mac.substring(0, 8));
    }

    /** "04:95:E6=Tenda,B4:0F:3B=Tenda" → prefix → maker. Entries that are not a MAC prefix are ignored. */
    public static Map<String, String> parseVendors(String setting) {
        Map<String, String> vendors = new LinkedHashMap<>();
        if (setting == null) {
            return vendors;
        }
        for (String entry : setting.split(",")) {
            String[] parts = entry.trim().split("=", 2);
            String prefix = parts[0].trim().toUpperCase(Locale.ROOT).replace('-', ':');
            if (prefix.matches("([0-9A-F]{2}:){2}[0-9A-F]{2}")) {
                vendors.put(prefix, parts.length > 1 && !parts[1].isBlank() ? parts[1].trim() : "Access point");
            }
        }
        return vendors;
    }

    private static long[] cidrRange(String cidr) {
        if (cidr == null || !cidr.contains("/")) {
            return null;
        }
        String[] parts = cidr.trim().split("/");
        Long address = ipv4(parts[0]);
        try {
            int bits = Integer.parseInt(parts[1]);
            if (address == null || bits < 0 || bits > 32) {
                return null;
            }
            long mask = bits == 0 ? 0 : (0xFFFFFFFFL << (32 - bits)) & 0xFFFFFFFFL;
            long start = address & mask;
            return new long[]{start, start | (~mask & 0xFFFFFFFFL)};
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long ipv4(String value) {
        if (value == null) {
            return null;
        }
        String[] octets = value.trim().split("\\.");
        if (octets.length != 4) {
            return null;
        }
        long result = 0;
        for (String octet : octets) {
            try {
                int part = Integer.parseInt(octet);
                if (part < 0 || part > 255) {
                    return null;
                }
                result = (result << 8) | part;
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return result;
    }
}
