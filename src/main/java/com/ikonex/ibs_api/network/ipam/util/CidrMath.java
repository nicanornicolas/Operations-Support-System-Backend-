package com.ikonex.ibs_api.network.ipam.util;

import java.net.InetAddress;
import java.net.UnknownHostException;

public final class CidrMath {

    private static final long IPV4_SPACE = 1L << 32;

    private CidrMath() {
    }

    public static int usableHostCountMinusNetworkGatewayBroadcast(String cidr) {
        ParsedCidr parsed = parse(cidr);
        long size = parsed.prefixLength() == 0 ? IPV4_SPACE : 1L << (32 - parsed.prefixLength());
        long usable = Math.max(0L, size - 3L);
        return usable > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) usable;
    }

    public static boolean contains(String cidr, String ipAddress) {
        ParsedCidr parsed = parse(cidr);
        long ip = ipv4ToLong(ipAddress);
        long mask = parsed.prefixLength() == 0
                ? 0L
                : (0xFFFF_FFFFL << (32 - parsed.prefixLength())) & 0xFFFF_FFFFL;
        return (ip & mask) == (parsed.networkAddress() & mask);
    }

    private static ParsedCidr parse(String cidr) {
        if (cidr == null || !cidr.contains("/")) {
            throw new IllegalArgumentException("CIDR must be IPv4/prefix: " + cidr);
        }
        String[] parts = cidr.trim().split("/", 2);
        int prefix = Integer.parseInt(parts[1]);
        if (prefix < 0 || prefix > 32) {
            throw new IllegalArgumentException("IPv4 CIDR prefix must be between 0 and 32: " + cidr);
        }
        return new ParsedCidr(ipv4ToLong(parts[0]), prefix);
    }

    private static long ipv4ToLong(String value) {
        try {
            byte[] bytes = InetAddress.getByName(value.trim()).getAddress();
            if (bytes.length != 4) {
                throw new IllegalArgumentException("Only IPv4 addresses are supported: " + value);
            }
            long result = 0L;
            for (byte b : bytes) {
                result = (result << 8) | (b & 0xFFL);
            }
            return result;
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Invalid IPv4 address: " + value, e);
        }
    }

    private record ParsedCidr(long networkAddress, int prefixLength) {
    }
}
