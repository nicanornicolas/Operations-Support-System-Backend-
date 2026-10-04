package com.ikonex.ibs_api.systemsetup;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Converts API role labels and stored role codes to the canonical repository code. */
public final class RoleCodes {
    private static final Map<String, String> CODES = Map.ofEntries(
            Map.entry("SYSADMIN", "SYSADMIN"), Map.entry("ADMIN", "01"), Map.entry("01", "01"),
            Map.entry("MANAGEMENT", "02"), Map.entry("CUSTOMER_SERVICE", "02"), Map.entry("02", "02"),
            Map.entry("FINANCE_MANAGER", "03"), Map.entry("FINM", "03"), Map.entry("FIN", "03"),
            Map.entry("03", "03"),
            Map.entry("FINANCE_OFFICER", "03"), Map.entry("NETWORK_PARTNER", "04"),
            Map.entry("INVESTOR", "04"), Map.entry("04", "04"),
            Map.entry("CUSTOMER", "05"), Map.entry("05", "05"));

    private RoleCodes() {}

    public static Optional<String> normalize(String role) {
        if (role == null || role.isBlank()) return Optional.empty();
        String key = role.trim().toUpperCase(Locale.ROOT);
        if (key.startsWith("ROLE_")) key = key.substring(5);
        return Optional.ofNullable(CODES.get(key));
    }

    public static String normalizeOrOriginal(String role) {
        return normalize(role).orElse(role == null ? null : role.trim().toUpperCase(Locale.ROOT));
    }

    /** All recognised alias labels (upper-case), including the stored codes themselves. */
    public static Set<String> aliases() {
        return CODES.keySet();
    }
}
