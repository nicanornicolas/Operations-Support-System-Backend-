package com.ikonex.ibs_api.networkdevice.portal;

import java.util.Locale;

/**
 * How the hotspot portal must identify the serving router ({@code hotspot.router-id.mode}).
 * <ul>
 *   <li>{@code OFF}: the signed router id is ignored; the router is found as before
 *       (RouterOS identity name, then client IP).</li>
 *   <li>{@code ACCEPT}: a signed router id decides when it is sent; requests without one
 *       still use the old lookup and are logged as {@code HOTSPOT_LEGACY_ROUTER_RESOLUTION}.</li>
 *   <li>{@code REQUIRE}: portal requests without a valid signed router id are refused.</li>
 * </ul>
 */
public enum PortalRouterMode {
    OFF, ACCEPT, REQUIRE;

    /** Any other value stops the app at startup, same as {@code tenancy.strict-binding}. */
    public static PortalRouterMode parse(String property, String value) {
        try {
            return valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid " + property + "=" + value + " (expected OFF, ACCEPT or REQUIRE)");
        }
    }
}
