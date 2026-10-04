package com.ikonex.ibs_api.bulkalerts.core.spi;

import java.util.Map;
import java.util.Optional;

/**
 * Host-system bridge for "who is calling" and "what is a tenant".
 * The core never reads the host's user or company tables directly; IBS
 * implements this over its JWT principal and companies table.
 */
public interface AlertTenantProvider {

    /**
     * Tenant of the current request. Empty for a platform administrator who has
     * not selected a tenant, or when running outside a request (schedulers).
     */
    Optional<String> currentTenantId();

    /** True for platform administrators (IBS: SYSADMIN), who may manage every tenant and the platform defaults. */
    boolean isPlatformAdmin();

    /** True when the caller may configure setups and alerts for their tenant. */
    boolean canManageAlerts();

    /** Username of the caller, used for audit columns and the realtime inbox. Empty outside a request. */
    Optional<String> currentUsername();

    boolean tenantExists(String tenantId);

    /**
     * Display details used as template placeholders. For tenantId = null return
     * the platform's own details.
     */
    TenantProfile profile(String tenantId);

    /**
     * @param name     tenant display name ({{tenantName}})
     * @param variables extra placeholders every template of this host may use
     *                 (IBS adds {{companyName}}); must include supportPhone/supportEmail when known
     */
    record TenantProfile(String tenantId, String name, Map<String, String> variables) {
    }
}
