package com.ikonex.ibs_api.networkdevice.client;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Parsers for RouterOS API replies. Both API clients store attribute words
 * without their leading {@code =} ({@code =ret=5} is read as key {@code ret}).
 */
public final class RouterOsReplies {

    /** Where both clients keep a sentence's reply word ({@code !re}, {@code !done}, {@code !trap}). */
    public static final String REPLY_KEY = ".reply";

    private RouterOsReplies() {
    }

    /**
     * True for a data row. Reads {@link #REPLY_KEY} because a row's own {@code type}
     * attribute (an interface is {@code ether}, {@code bridge}, ...) replaces the
     * {@code type} key that also holds the reply word.
     */
    public static boolean isRecord(Map<String, String> sentence) {
        String reply = sentence.get(REPLY_KEY);
        return "!re".equals(reply != null ? reply : sentence.get("type"));
    }

    /** RouterOS durations such as {@code 12ms345us}, {@code 1s20ms} or {@code 850us}, in whole milliseconds. */
    public static Integer durationMillis(String value) {
        if (value == null || value.isBlank()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)(ms|us|s|m)").matcher(value.trim());
        double millis = 0;
        boolean any = false;
        while (m.find()) {
            any = true;
            long n = Long.parseLong(m.group(1));
            switch (m.group(2)) {
                case "m" -> millis += n * 60_000d;
                case "s" -> millis += n * 1_000d;
                case "ms" -> millis += n;
                default -> millis += n / 1_000d;
            }
        }
        return any ? (int) Math.round(millis) : null;
    }

    /**
     * Number of entries a print returned: its data rows, or the {@code =ret=} of a
     * count-only reply when the router sent one. Null when the router refused the
     * command ({@code !trap}, {@code !fatal}): the count is unknown, which is not zero.
     */
    public static Integer rowCount(List<Map<String, String>> reply) {
        int rows = 0;
        for (Map<String, String> sentence : reply) {
            String type = sentence.get(REPLY_KEY) != null ? sentence.get(REPLY_KEY) : sentence.get("type");
            if ("!trap".equals(type) || "!fatal".equals(type)) {
                return null;
            }
            if (isRecord(sentence)) {
                rows++;
            } else if (sentence.get("ret") != null) {
                try {
                    return Integer.parseInt(sentence.get("ret").trim());
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return rows;
    }

    /** The router's own words for a refused command ({@code !trap} / {@code !fatal}), or "no reason given". */
    public static String refusalReason(List<Map<String, String>> reply) {
        for (Map<String, String> sentence : reply) {
            String type = sentence.get(REPLY_KEY) != null ? sentence.get(REPLY_KEY) : sentence.get("type");
            if ("!trap".equals(type) || "!fatal".equals(type)) {
                String message = sentence.get("message");
                String category = sentence.get("category");
                if (message != null && !message.isBlank()) {
                    return category != null ? message.trim() + " (category " + category.trim() + ")" : message.trim();
                }
            }
        }
        return "no reason given";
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
