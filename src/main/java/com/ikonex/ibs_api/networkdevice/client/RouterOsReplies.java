package com.ikonex.ibs_api.networkdevice.client;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Parsers for RouterOS API replies. Both API clients store attribute words
 * without their leading {@code =} ({@code =ret=5} is read as key {@code ret}).
 */
public final class RouterOsReplies {

    private RouterOsReplies() {
    }

    /** Value of a {@code =count-only=} print ({@code !done =ret=N}); 0 when absent. */
    public static int countOnly(List<Map<String, String>> reply) {
        for (Map<String, String> sentence : reply) {
            String ret = sentence.get("ret");
            if (ret != null) {
                try {
                    return Integer.parseInt(ret.trim());
                } catch (NumberFormatException ignored) {
                    return 0;
                }
            }
        }
        return 0;
    }

    /**
     * Board temperature from {@code /system/health/print}, or null when the board
     * has no sensor. RouterOS v6 returns one row with a {@code temperature}
     * attribute; v7 returns {@code name=…temperature… value=…} rows.
     */
    public static BigDecimal temperature(List<Map<String, String>> health) {
        for (Map<String, String> row : health) {
            if (!"!re".equals(row.get("type"))) continue;
            BigDecimal v6 = decimal(row.get("temperature"));
            if (v6 != null) return v6;
            String name = row.get("name");
            if (name != null && name.contains("temperature")) {
                BigDecimal v7 = decimal(row.get("value"));
                if (v7 != null) return v7;
            }
        }
        return null;
    }

    private static BigDecimal decimal(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return new BigDecimal(value.trim().replace("C", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
