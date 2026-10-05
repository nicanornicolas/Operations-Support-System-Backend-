package com.ikonex.ibs_api.networkdevice.portal;

import java.util.Optional;

/**
 * The router a hotspot-portal request was proven to come from (a valid signed router id).
 * Set by {@link PortalRouterFilter} for the duration of the request only.
 */
public final class PortalRouterContext {

    public record Router(Long deviceId, String companyCode, String name) {
    }

    private static final ThreadLocal<Router> CURRENT = new ThreadLocal<>();

    private PortalRouterContext() {
    }

    public static Optional<Router> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    static void set(Router router) {
        CURRENT.set(router);
    }

    static void clear() {
        CURRENT.remove();
    }
}
