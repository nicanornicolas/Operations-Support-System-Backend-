package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Chunk B: own company allowed, other company refused, for every kind of caller. */
@SuppressWarnings("deprecation")
class CompanyAccessTest {

    private static final UUID BDK = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADR = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private CompanyAccess access;

    @BeforeEach
    void setUp() {
        CompanyRepository companies = mock(CompanyRepository.class);
        when(companies.findAll()).thenReturn(List.of(
                TestTenantRunners.company(BDK, "CMP-BDK-001"), TestTenantRunners.company(ADR, "CMP-ADR-001")));
        TenantRegistry registry = new TenantRegistry(companies);
        registry.refresh();
        registry.publishInstance();
        access = new CompanyAccess(registry);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private static void signIn(String role, String company) {
        UserPrincipal user = UserPrincipal.builder().username("u").role(role).companyId(company).companyScope(company).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @Test
    void staffReachTheirOwnCompanyOnly() {
        for (String role : List.of("01", "02", "03", "05")) {
            signIn(role, "cmp-bdk-001");
            assertTrue(access.allows("CMP-BDK-001"), role);
            assertFalse(access.allows("CMP-ADR-001"), role);
            assertFalse(access.allows(null), role);            // a record with no company belongs to nobody
            assertFalse(access.allowsTenant(ADR), role);
        }
    }

    @Test
    void anAccountWithoutACompanyReachesNothing() {
        signIn("01", null);
        assertFalse(access.allows("CMP-BDK-001"));
        signIn("04", null);                                    // investor
        assertFalse(access.allows("CMP-BDK-001"));
    }

    @Test
    void sysadminReachesAllCompaniesOrOnlyTheSelectedOne() {
        signIn("SYSADMIN", null);
        assertTrue(access.allows("CMP-BDK-001"));
        assertTrue(access.allows("CMP-ADR-001"));

        com.ikonex.ibs_api.security.context.TenantContext.setCompanyCode("CMP-ADR-001");
        assertTrue(access.allows("CMP-ADR-001"));
        assertFalse(access.allows("CMP-BDK-001"));
    }

    @Test
    void backgroundWorkReachesTheCompanyItIsBoundTo() {
        assertFalse(access.allows("CMP-BDK-001"));             // unbound work reaches nothing

        TenantContext.bind(new Binding(BDK, Scope.TENANT, "job", null, null));
        assertTrue(access.allows("CMP-BDK-001"));
        assertFalse(access.allows("CMP-ADR-001"));

        TenantContext.bind(new Binding(null, Scope.PLATFORM, "job", null, null));
        assertTrue(access.allows("CMP-ADR-001"));

        TenantContext.bind(new Binding(null, Scope.INVESTOR, "inv", UUID.randomUUID(), null));
        assertFalse(access.allows("CMP-ADR-001"));
    }

    @Test
    void anotherCompanysRecordIsReportedAsNotFound() {
        signIn("01", "CMP-BDK-001");
        access.requireOrNotFound("CMP-BDK-001", "Customer not found");
        ApiException refused = assertThrows(ApiException.class,
                () -> access.requireOrNotFound("CMP-ADR-001", "Customer not found"));
        assertEquals(HttpStatus.NOT_FOUND, refused.getStatus());
        assertEquals("Customer not found", refused.getMessage());
    }
}
