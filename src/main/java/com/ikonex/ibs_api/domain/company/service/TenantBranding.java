package com.ikonex.ibs_api.domain.company.service;

/**
 * Public brand tokens for one tenant (Company ≡ Tenant).
 *
 * Deliberately excludes everything sensitive (payment accounts, secrets,
 * internal ids) — this record is the only payload the public branding endpoint
 * may serve.
 */
public record TenantBranding(
        String code,
        String name,
        String alias,
        String subdomain,
        String primaryColor,
        String secondaryColor,
        String logoUrl,
        String supportPhone,
        String supportEmail) {
}