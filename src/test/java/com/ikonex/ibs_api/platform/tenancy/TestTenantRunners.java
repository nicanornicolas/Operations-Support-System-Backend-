package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A real {@link TenantRunner} over a fixed list of companies, for scheduled-job unit tests. */
public final class TestTenantRunners {

    private TestTenantRunners() {
    }

    public static TenantRunner of(Company... companies) {
        CompanyRepository repository = mock(CompanyRepository.class);
        when(repository.findAll()).thenReturn(List.of(companies));
        TenantRegistry registry = new TenantRegistry(repository);
        registry.refresh();
        return new TenantRunner(repository, registry);
    }

    public static Company company(UUID id, String code) {
        Company company = new Company();
        company.setId(id);
        company.setCode(code);
        company.setIsActive(true);
        return company;
    }
}
