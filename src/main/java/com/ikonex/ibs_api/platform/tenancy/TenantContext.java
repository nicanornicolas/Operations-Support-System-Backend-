package com.ikonex.ibs_api.platform.tenancy;

import java.util.Optional;
import java.util.UUID;

/**
 * The single tenant binding for the current thread (blueprint 13.8).
 * <p>
 * Exactly one ThreadLocal exists for tenancy. The legacy
 * {@code security.context.TenantContext} is a stateless facade over this class
 * and is removed in R4.
 * </p>
 * <p>
 * {@code legacyCompanyCode} carries the raw company code a legacy caller set,
 * verbatim, so the facade keeps its exact historical semantics during the
 * transition: an unknown code is preserved (and fails closed downstream) instead
 * of silently becoming "no context", which for SYSADMIN would mean "all companies".
 * </p>
 */
public final class TenantContext {

    public enum Scope { TENANT, PLATFORM, INVESTOR }

    public record Binding(UUID tenantId, Scope scope, String actor, UUID investorId, String legacyCompanyCode) {

        public static Binding forLegacyCompanyCode(UUID tenantId, String companyCode) {
            return new Binding(tenantId, Scope.TENANT, null, null, companyCode);
        }
    }

    private static final ThreadLocal<Binding> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static Optional<Binding> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static void bind(Binding binding) {
        if (binding == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(binding);
        }
    }

    public static void clear() {
        CURRENT.remove();
    }
}
