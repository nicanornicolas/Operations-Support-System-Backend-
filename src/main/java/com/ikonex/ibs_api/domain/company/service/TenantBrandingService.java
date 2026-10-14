package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.Set;

/**
 * Track 2 — tenant-brand resolution.
 *
 * Host → brand resolution with a **custom-domain-first** pipeline. The FQDN
 * custom-domain match runs before any subdomain-label extraction so a host
 * whose first label collides with a platform label (e.g. {@code billing.} or
 * {@code api.}) is never swallowed by the excluded-label check.
 *
 * This is BRAND resolution only — it never touches the data plane. RLS stays
 * exclusively in {@code ScopedQueryService}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantBrandingService {

    private static final Set<String> EXCLUDED_LABELS = Set.of(
            "www", "api", "docs", "app", "cdn", "static", "auth", "billing",
            "localhost", "127.0.0.1"
    );

    private final CompanyRepository companyRepository;

    public Optional<TenantBranding> resolveByHost(String host) {
        String normalized = normalizeHost(host);
        if (normalized.isBlank() || isBareLocalhost(normalized)) {
            return Optional.empty();
        }

        // Step 2 FIRST — exact FQDN custom-domain match wins over any label parse.
        Optional<TenantBranding> byCustomDomain = companyRepository
                .findByCustomDomainIgnoreCase(normalized)
                .filter(Company::getIsActive)
                .map(this::toBranding);
        if (byCustomDomain.isPresent()) {
            return byCustomDomain;
        }

        // Step 3 — subdomain label extraction (only reached when Step 2 missed).
        String label = extractSubdomainLabel(normalized);
        if (label == null) {
            return Optional.empty();
        }
        return companyRepository.findBySubdomainIgnoreCase(label)
                .filter(Company::getIsActive)
                .map(this::toBranding);
    }

    public Optional<TenantBranding> resolveByCode(String companyCode) {
        if (companyCode == null || companyCode.isBlank()) {
            return Optional.empty();
        }
        // what a person types on the sign-in page: the code, the short name or the subdomain
        String value = companyCode.trim();
        return companyRepository.findByCode(value.toUpperCase(java.util.Locale.ROOT))
                .or(() -> companyRepository.findByCode(value))
                .or(() -> companyRepository.findByAliasIgnoreCase(value))
                .or(() -> companyRepository.findBySubdomainIgnoreCase(value))
                .filter(Company::getIsActive)
                .map(this::toBranding);
    }

    /** Host path first; falls back to the company code when the host yields no tenant. */
    public Optional<TenantBranding> resolve(String host, String companyCode) {
        Optional<TenantBranding> byHost = resolveByHost(host);
        return byHost.isPresent() ? byHost : resolveByCode(companyCode);
    }

    private TenantBranding toBranding(Company company) {
        return new TenantBranding(
                company.getCode(),
                company.getName(),
                company.getAlias(),
                company.getSubdomain(),
                company.getPrimaryColor(),
                company.getSecondaryColor(),
                company.getLogoUrl(),
                company.getSupportPhone(),
                company.getSupportEmail());
    }

    private static String normalizeHost(String host) {
        if (host == null) return "";
        String lower = host.trim().toLowerCase();
        int scheme = lower.indexOf("://");
        if (scheme >= 0) {
            lower = lower.substring(scheme + 3);
        }
        int slash = lower.indexOf('/');
        if (slash >= 0) lower = lower.substring(0, slash);
        int port = lower.lastIndexOf(':');
        if (port > 0 && lower.indexOf('.') < port) {
            lower = lower.substring(0, port);
        }
        return lower;
    }

    /**
     * Returns the tenant label for hosts with ≥3 DNS labels, or {@code null} for
     * apex (2-label) hosts and hosts whose first label is an excluded platform
     * label. {@code null} means "no tenant" and the caller falls through.
     */
    private static String extractSubdomainLabel(String host) {
        String[] labels = host.split("\\.");
        if (labels.length < 3) {
            return null;
        }
        String first = labels[0];
        if (EXCLUDED_LABELS.contains(first)) {
            return null;
        }
        return first;
    }

    private static boolean isBareLocalhost(String host) {
        return "localhost".equals(host) || host.startsWith("127.")
                || "::1".equals(host) || "0:0:0:0:0:0:0:1".equals(host);
    }
}