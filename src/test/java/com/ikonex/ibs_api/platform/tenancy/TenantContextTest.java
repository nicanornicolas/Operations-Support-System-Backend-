package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("deprecation")
class TenantContextTest {

    private static final UUID BDK = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private TenantRegistry registry;

    @BeforeEach
    void setUp() {
        CompanyRepository companyRepository = mock(CompanyRepository.class);
        Company bedak = new Company();
        bedak.setId(BDK);
        bedak.setCode("CMP-BDK-001");
        when(companyRepository.findAll()).thenReturn(List.of(bedak));
        registry = new TenantRegistry(companyRepository);
        registry.publishInstance();
        registry.refresh();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        registry.unpublishInstance();
    }

    @Test
    void registryMatchesCodesLikeTheDatabaseTrigger() {
        assertEquals(BDK, registry.getId("CMP-BDK-001"));
        assertEquals(BDK, registry.getId("  cmp-bdk-001 "));
        assertEquals("CMP-BDK-001", registry.getCode(BDK));
        assertNull(registry.getId("bdk"), "aliases are a backfill concern, never resolved at runtime");
    }

    @Test
    void legacyFacadeWritesTheSingleBinding() {
        com.ikonex.ibs_api.security.context.TenantContext.setCompanyCode("CMP-BDK-001");

        TenantContext.Binding binding = TenantContext.current().orElseThrow();
        assertEquals(BDK, binding.tenantId());
        assertEquals(TenantContext.Scope.TENANT, binding.scope());
        assertEquals("CMP-BDK-001", com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode());

        com.ikonex.ibs_api.security.context.TenantContext.clear();
        assertTrue(TenantContext.current().isEmpty());
    }

    @Test
    void unknownCodeIsPreservedSoItFailsClosedDownstream() {
        // Dropping an unknown code would read as "no context" = SYSADMIN union of all companies.
        com.ikonex.ibs_api.security.context.TenantContext.setCompanyCode("CMP-XXX-999");

        assertEquals("CMP-XXX-999", com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode());
        assertNull(TenantContext.current().orElseThrow().tenantId());
    }
}
