package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantRegistryStartupTest {

    private static Company company(UUID id, String code) {
        Company company = new Company();
        company.setId(id);
        company.setCode(code);
        return company;
    }

    @Test
    void aLookupBeforeTheStartupRefreshLoadsTheCompanies() {
        UUID id = UUID.randomUUID();
        CompanyRepository repository = mock(CompanyRepository.class);
        when(repository.findAll()).thenReturn(List.of(company(id, "CMP-ADR-001")));
        TenantRegistry registry = new TenantRegistry(repository);

        assertEquals(id, registry.getId(" cmp-adr-001 "));
        assertEquals("CMP-ADR-001", registry.getCode(id));
        verify(repository, times(1)).findAll();
    }

    @Test
    void aRefreshDropsCompaniesThatAreGoneAndKeepsTheRest() {
        UUID kept = UUID.randomUUID();
        UUID gone = UUID.randomUUID();
        CompanyRepository repository = mock(CompanyRepository.class);
        when(repository.findAll())
                .thenReturn(List.of(company(kept, "CMP-A"), company(gone, "CMP-B")))
                .thenReturn(List.of(company(kept, "CMP-A")));
        TenantRegistry registry = new TenantRegistry(repository);
        registry.refresh();
        registry.refresh();

        assertEquals(kept, registry.getId("CMP-A"));
        assertNull(registry.getId("CMP-B"));
        assertNull(registry.getCode(gone));
    }

    @Test
    void aLookupMadeByTheLoadItselfDoesNotLoadAgain() {
        UUID id = UUID.randomUUID();
        CompanyRepository repository = mock(CompanyRepository.class);
        TenantRegistry registry = new TenantRegistry(repository);
        when(repository.findAll()).thenAnswer(call -> {
            registry.getId("CMP-A");   // what a company-aware connection does while loading
            return List.of(company(id, "CMP-A"));
        });

        assertEquals(id, registry.getId("CMP-A"));
        verify(repository, times(1)).findAll();
    }
}
