package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertTenantProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Optional;

/**
 * Single place that enforces tenant isolation for every API call.
 * <ul>
 *   <li>A tenant user only ever reads and writes their own tenant's rows.</li>
 *   <li>Platform rows (tenantId = null) are managed only by platform admins;
 *       tenants may read platform templates (to copy them) but never platform credentials.</li>
 *   <li>A platform admin targets a tenant with {@code tenantId}, or the platform
 *       defaults with the keyword {@value #PLATFORM}.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class TenantScope {

    /** Request keyword meaning "the platform defaults" (tenant_id NULL). */
    public static final String PLATFORM = "PLATFORM";

    private final AlertTenantProvider tenants;

    /** Which rows a list query may return. tenantId null + allTenants false means platform rows only. */
    public record ReadScope(boolean allTenants, String tenantId, boolean includePlatform) {
    }

    public String username() {
        return tenants.currentUsername().orElse("system");
    }

    /** Username of the signed-in caller; for per-user features like the inbox. */
    public String requireUsername() {
        return tenants.currentUsername()
                .orElseThrow(() -> new BulkAlertException(org.springframework.http.HttpStatus.UNAUTHORIZED,
                        "UNAUTHORIZED", "Sign in to view notifications.", null));
    }

    public boolean isPlatformAdmin() {
        return tenants.isPlatformAdmin();
    }

    public void requireManager() {
        if (!tenants.canManageAlerts()) {
            throw BulkAlertException.forbidden("You do not have permission to manage alerts.");
        }
    }

    public void requirePlatformAdmin() {
        if (!tenants.isPlatformAdmin()) {
            throw BulkAlertException.forbidden("Only a system administrator can do this.");
        }
    }

    /**
     * Tenant a create/update applies to.
     *
     * @param requested tenantId from the request, {@value #PLATFORM}, or null
     * @return tenant id, or null for the platform defaults
     */
    public String writeTenant(String requested) {
        requireManager();
        if (tenants.isPlatformAdmin()) {
            if (isPlatformKeyword(requested)) {
                return null;
            }
            String tenant = hasText(requested) ? requested.trim() : tenants.currentTenantId().orElse(null);
            if (tenant == null) {
                throw BulkAlertException.badRequest(
                        "Choose a company (tenantId) or use tenantId=\"" + PLATFORM + "\" for the platform defaults.");
            }
            return requireExisting(tenant);
        }
        String own = ownTenant();
        if (hasText(requested) && !own.equals(requested.trim())) {
            throw BulkAlertException.forbidden("You can only manage alerts for your own company.");
        }
        return own;
    }

    /** Scope for list endpoints. */
    public ReadScope readScope(String requested, boolean includePlatformForTenants) {
        if (tenants.isPlatformAdmin()) {
            if (isPlatformKeyword(requested)) {
                return new ReadScope(false, null, true);
            }
            if (hasText(requested)) {
                return new ReadScope(false, requireExisting(requested.trim()), includePlatformForTenants);
            }
            return tenants.currentTenantId()
                    .map(t -> new ReadScope(false, t, includePlatformForTenants))
                    .orElse(new ReadScope(true, null, true));
        }
        String own = ownTenant();
        if (hasText(requested) && !isPlatformKeyword(requested) && !own.equals(requested.trim())) {
            throw BulkAlertException.forbidden("You can only view your own company's alerts.");
        }
        return new ReadScope(false, own, includePlatformForTenants);
    }

    /** Tenant for operations that must target one real tenant (e.g. sending a campaign). */
    public String operationalTenant(String requested) {
        String tenant = writeTenant(requested);
        if (tenant == null) {
            throw BulkAlertException.badRequest("Choose a company: this action cannot run on the platform defaults.");
        }
        return tenant;
    }

    /** Throws unless the caller may change a row owned by {@code rowTenant}. */
    public void assertCanModify(String rowTenant) {
        requireManager();
        if (tenants.isPlatformAdmin()) {
            return;
        }
        if (rowTenant == null) {
            throw BulkAlertException.forbidden(
                    "Platform defaults can only be changed by a system administrator. Copy the template to customise it.");
        }
        if (!Objects.equals(rowTenant, ownTenant())) {
            throw BulkAlertException.forbidden("This item belongs to another company.");
        }
    }

    /** Throws unless the caller may read a row owned by {@code rowTenant}. */
    public void assertCanRead(String rowTenant, boolean platformReadable) {
        if (tenants.isPlatformAdmin()) {
            return;
        }
        if (rowTenant == null && platformReadable) {
            return;
        }
        if (!Objects.equals(rowTenant, ownTenant())) {
            throw BulkAlertException.forbidden("This item belongs to another company.");
        }
    }

    public Optional<String> currentTenant() {
        return tenants.currentTenantId();
    }

    private String ownTenant() {
        return tenants.currentTenantId()
                .orElseThrow(() -> BulkAlertException.forbidden("Your account is not linked to a company."));
    }

    private String requireExisting(String tenant) {
        if (!tenants.tenantExists(tenant)) {
            throw BulkAlertException.badRequest("Unknown company: " + tenant);
        }
        return tenant;
    }

    private static boolean isPlatformKeyword(String value) {
        return value != null && PLATFORM.equalsIgnoreCase(value.trim());
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
