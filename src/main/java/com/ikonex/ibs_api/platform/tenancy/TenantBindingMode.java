package com.ikonex.ibs_api.platform.tenancy;

import java.util.Locale;

/**
 * How strictly database work must carry a company binding ({@code tenancy.strict-binding}).
 * <ul>
 *   <li>{@code OFF}: nothing is sent to the database, nothing is recorded.</li>
 *   <li>{@code LOG}: the binding is sent to the database; work without one is recorded
 *       and allowed.</li>
 *   <li>{@code ENFORCE}: once the app is up, database work without a binding is refused.</li>
 * </ul>
 */
public enum TenantBindingMode {
    OFF, LOG, ENFORCE;

    /** Any other value stops the app at startup, same as {@code rbac.enforcement}. */
    public static TenantBindingMode parse(String value) {
        try {
            return valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "Invalid tenancy.strict-binding=" + value + " (expected OFF, LOG or ENFORCE)");
        }
    }
}
