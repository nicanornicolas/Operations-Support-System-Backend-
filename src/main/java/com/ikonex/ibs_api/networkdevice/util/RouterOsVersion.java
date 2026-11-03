package com.ikonex.ibs_api.networkdevice.util;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The RouterOS version a router reports when it fetches its provisioning script, as
 * {@code /system resource get version} prints it ("7.16.2 (stable)", "6.49.20 (long-term)",
 * "7.17rc3 (testing)"). Only major and minor matter for provisioning.
 */
public record RouterOsVersion(int major, int minor) implements Comparable<RouterOsVersion> {

    /** The oldest RouterOS the provisioning script is written for (router provisioning guide, 4.4). */
    public static final RouterOsVersion MINIMUM_ZTP = new RouterOsVersion(7, 14);

    private static final Pattern VERSION = Pattern.compile("^\\s*(\\d{1,2})\\.(\\d{1,3})");

    /** Empty when the value is missing or is not a RouterOS version (a command issued earlier sends none). */
    public static Optional<RouterOsVersion> parse(String reported) {
        if (reported == null) {
            return Optional.empty();
        }
        Matcher m = VERSION.matcher(reported);
        if (!m.find()) {
            return Optional.empty();
        }
        return Optional.of(new RouterOsVersion(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))));
    }

    /** RouterOS 7.14 or later. */
    public boolean supportsZtp() {
        return compareTo(MINIMUM_ZTP) >= 0;
    }

    @Override
    public int compareTo(RouterOsVersion other) {
        return major != other.major ? Integer.compare(major, other.major) : Integer.compare(minor, other.minor);
    }

    @Override
    public String toString() {
        return major + "." + minor;
    }
}
