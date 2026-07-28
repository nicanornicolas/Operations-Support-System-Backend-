package com.ikonex.ibs_api.common.util;

import java.util.Locale;

public final class MacUtils {
    private MacUtils() {
    }

    public static String normalize(String mac) {
        if (mac == null) {
            throw new IllegalArgumentException("MAC address is required");
        }
        String cleaned = mac.trim()
                .replace(":", "")
                .replace("-", "")
                .replace(".", "")
                .toUpperCase(Locale.ROOT);
        if (!cleaned.matches("[0-9A-F]{12}")) {
            throw new IllegalArgumentException("MAC address must contain 12 hex characters");
        }
        return cleaned.replaceAll("(.{2})(?!$)", "$1:");
    }
}
