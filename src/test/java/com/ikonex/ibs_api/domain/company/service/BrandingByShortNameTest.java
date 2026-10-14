package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The sign-in page finds a company by what people type: code, short name or subdomain. */
class BrandingByShortNameTest {

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final Company bedak = Company.builder().code("CMP-BEDAK").name("Bedak Networks").alias("bedak").isActive(true).build();

    @Test
    void theShortNameFindsTheCompany() {
        when(companies.findByCode(anyString())).thenReturn(Optional.empty());
        when(companies.findByAliasIgnoreCase("Bedak")).thenReturn(Optional.of(bedak));
        assertEquals("CMP-BEDAK", service().resolveByCode("Bedak").orElseThrow().code());
    }

    @Test
    void theCodeInLowerCaseFindsTheCompany() {
        when(companies.findByCode("CMP-BEDAK")).thenReturn(Optional.of(bedak));
        assertTrue(service().resolveByCode("cmp-bedak").isPresent());
    }

    private TenantBrandingService service() {
        return new TenantBrandingService(companies);
    }
}
