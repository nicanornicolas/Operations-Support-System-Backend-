package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Track 2 — tenant-brand resolution pipeline.
 *
 * Critical coverage: the custom-domain check runs BEFORE the excluded-label
 * check, so {@code billing.adrinold.co.ke} (whose first label is on the
 * excluded list) still resolves via its custom domain.
 */
class TenantBrandingServiceTest {

    private final CompanyRepository repository = mock(CompanyRepository.class);
    private final TenantBrandingService service = new TenantBrandingService(repository);

    private final Company beesmart = company("CMP-BSM-001", "Beesmart", "BSM", "beesmart", "#3b82f6", true);
    private final Company beedak = company("CMP-BDK-001", "Bedak", "BDK", "beedak", "#10b981", true);
    private final Company adrinold = company("CMP-ADR-001", "Adrinold", "ADR", "adrinold", "#f59e0b", true);
    private final Company inactive = company("CMP-BSM-002", "Ghost", "GST", "ghost", "#000000", false);

    private final Company adrinoldWithCustomDomain;

    TenantBrandingServiceTest() {
        adrinoldWithCustomDomain = Company.builder()
                .code("CMP-ADR-001")
                .name("Adrinold")
                .alias("ADR")
                .isActive(true)
                .subdomain("adrinold")
                .customDomain("billing.adrinold.co.ke")
                .customDomainVerified(true)
                .primaryColor("#f59e0b")
                .secondaryColor("#18181b")
                .build();
        // resolveByHost never leans on findByCode; stub it harmlessly.
        when(repository.findByCode(anyString())).thenReturn(Optional.empty());
        when(repository.findBySubdomainIgnoreCase("beesmart")).thenReturn(Optional.of(beesmart));
        when(repository.findBySubdomainIgnoreCase("beedak")).thenReturn(Optional.of(beedak));
        when(repository.findBySubdomainIgnoreCase("adrinold")).thenReturn(Optional.of(adrinold));
        when(repository.findBySubdomainIgnoreCase("ghost")).thenReturn(Optional.of(inactive));
        when(repository.findByCustomDomainIgnoreCase("billing.adrinold.co.ke")).thenReturn(Optional.of(adrinoldWithCustomDomain));
    }

    @Test
    void resolvesTenantFromSubdomain() {
        Optional<TenantBranding> branding = service.resolveByHost("beesmart.beesmartbedak.com");
        assertTrue(branding.isPresent());
        assertEquals("CMP-BSM-001", branding.get().code());
        assertEquals("#3b82f6", branding.get().primaryColor());
    }

    @Test
    void customDomainMaximalHostWinsBeforeExcludedLabelCheck() {
        // First label "billing" is on the excluded list, but the FQDN custom
        // domain must resolve BEFORE the exclusion is consulted.
        Optional<TenantBranding> branding = service.resolveByHost("billing.adrinold.co.ke:8381");
        assertTrue(branding.isPresent());
        assertEquals("CMP-ADR-001", branding.get().code());
        assertEquals("#f59e0b", branding.get().primaryColor());
    }

    @Test
    void excludedLabelsReturnNoTenant() {
        assertFalse(service.resolveByHost("www.beesmartbedak.com").isPresent());
        assertFalse(service.resolveByHost("api.beesmartbedak.com").isPresent());
        assertFalse(service.resolveByHost("auth.adrinold.co.ke").isPresent());
    }

    @Test
    void apexHostReturnsNoTenant() {
        assertFalse(service.resolveByHost("beesmartbedak.com").isPresent());
    }

    @Test
    void unknownSubdomainReturnsNoTenant() {
        assertFalse(service.resolveByHost("evil.beesmartbedak.com").isPresent());
    }

    @Test
    void inactiveCompanyReturnsNoTenant() {
        assertFalse(service.resolveByHost("ghost.beesmartbedak.com").isPresent());
    }

    @Test
    void localhostReturnsNoTenant() {
        assertFalse(service.resolveByHost("localhost").isPresent());
        assertFalse(service.resolveByHost("127.0.0.1").isPresent());
    }

    @Test
    void resolveByCodeReturnsActiveCompany() {
        when(repository.findByCode("CMP-BDK-001")).thenReturn(Optional.of(beedak));
        Optional<TenantBranding> branding = service.resolveByCode("CMP-BDK-001");
        assertTrue(branding.isPresent());
        assertEquals("CMP-BDK-001", branding.get().code());
        assertEquals("#10b981", branding.get().primaryColor());
    }

    @Test
    void resolveByCodeRejectsUnknown() {
        assertFalse(service.resolveByCode("CMP-XXX-999").isPresent());
    }

    @Test
    void resolvePrefersHostThenFallsBackToCode() {
        when(repository.findByCode("CMP-BDK-001")).thenReturn(Optional.of(beedak));
        Optional<TenantBranding> byHost = service.resolve("beesmart.beesmartbedak.com", "CMP-BDK-001");
        assertEquals("CMP-BSM-001", byHost.get().code());

        Optional<TenantBranding> byCode = service.resolve("unknown.test.co.ke", "CMP-BDK-001");
        assertEquals("CMP-BDK-001", byCode.get().code());
    }

    private static Company company(String code, String name, String alias, String subdomain, String color, boolean active) {
        return Company.builder()
                .code(code)
                .name(name)
                .alias(alias)
                .isActive(active)
                .subdomain(subdomain)
                .primaryColor(color)
                .secondaryColor("#18181b")
                .build();
    }
}