package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tier 3.1: who gets which company binding, and that it follows the work onto other
 * threads and never leaks to the next task.
 */
@SuppressWarnings("deprecation")
class TenantBindingTest {

    private static final UUID BDK = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADR = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID INVESTOR = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private CompanyRepository companyRepository;
    private TenantRegistry registry;
    private TenantBindingResolver resolver;

    private static Company company(UUID id, String code, boolean active) {
        Company c = new Company();
        c.setId(id);
        c.setCode(code);
        c.setIsActive(active);
        return c;
    }

    private static UserPrincipal caller(String role, String company) {
        return UserPrincipal.builder().username("caller").role(role)
                .companyId(company).companyScope(company).investorScope(INVESTOR).build();
    }

    @BeforeEach
    void setUp() {
        companyRepository = mock(CompanyRepository.class);
        when(companyRepository.findAll()).thenReturn(List.of(
                company(BDK, "CMP-BDK-001", true), company(ADR, "CMP-ADR-001", true)));
        registry = new TenantRegistry(companyRepository);
        registry.refresh();
        registry.publishInstance();
        resolver = new TenantBindingResolver(registry);
    }

    @AfterEach
    void tearDown() {
        registry.unpublishInstance();
        TenantContext.clear();
    }

    @Test
    void anonymousRequestGetsNoBinding() {
        assertNull(resolver.resolve(null, "CMP-BDK-001"));
    }

    @Test
    void staffAreBoundToTheirOwnCompanyAndCannotSelectAnother() {
        for (String role : List.of("01", "02", "03", "05")) {
            Binding binding = resolver.resolve(caller(role, "cmp-bdk-001 "), "CMP-ADR-001");
            assertEquals(BDK, binding.tenantId(), role);
            assertEquals(Scope.TENANT, binding.scope(), role);
            assertEquals("caller", binding.actor(), role);
            // the legacy facade must keep meaning "company selected by a SYSADMIN"
            assertNull(binding.legacyCompanyCode(), role);
        }
    }

    @Test
    void staffWithoutACompanyAreBoundToNothing() {
        Binding binding = resolver.resolve(caller("03", null), null);
        assertEquals(Scope.TENANT, binding.scope());
        assertNull(binding.tenantId());
    }

    @Test
    void sysadminIsPlatformWideUntilACompanyIsSelected() {
        Binding all = resolver.resolve(caller("SYSADMIN", null), "ALL");
        assertEquals(Scope.PLATFORM, all.scope());
        assertNull(all.tenantId());
        assertNull(all.legacyCompanyCode());

        Binding selected = resolver.resolve(caller("SYSADMIN", null), " CMP-ADR-001 ");
        assertEquals(Scope.TENANT, selected.scope());
        assertEquals(ADR, selected.tenantId());
        assertEquals("CMP-ADR-001", selected.legacyCompanyCode());
    }

    @Test
    void sysadminSelectingAnUnknownCompanyFailsClosed() {
        Binding binding = resolver.resolve(caller("SYSADMIN", null), "CMP-NOPE-001");
        assertEquals(Scope.TENANT, binding.scope());      // never widens to PLATFORM
        assertNull(binding.tenantId());
        assertEquals("CMP-NOPE-001", binding.legacyCompanyCode());
    }

    @Test
    void investorIsPinnedToTheirInvestorIdNotToACompany() {
        for (String role : List.of("04", "INVESTOR")) {
            Binding binding = resolver.resolve(caller(role, "CMP-BDK-001"), null);
            assertEquals(Scope.INVESTOR, binding.scope(), role);
            assertEquals(INVESTOR, binding.investorId(), role);
            assertNull(binding.tenantId(), role);
        }
    }

    @Test
    void asyncWorkRunsWithTheSubmittersBindingAndLeavesTheWorkerClean() throws Exception {
        Binding request = new Binding(BDK, Scope.TENANT, "caller", null, null);
        TenantContext.bind(request);
        AtomicReference<Binding> seen = new AtomicReference<>();
        Runnable decorated = TenantTaskDecorator.propagating()
                .decorate(() -> seen.set(TenantContext.current().orElse(null)));
        TenantContext.clear();

        AtomicReference<Binding> after = new AtomicReference<>(request);
        Thread worker = new Thread(() -> {
            decorated.run();
            after.set(TenantContext.current().orElse(null));
        });
        worker.start();
        worker.join();

        assertEquals(request, seen.get());
        assertNull(after.get());
    }

    @Test
    void scheduledWorkStartsWithPlatformScope() {
        AtomicReference<Binding> seen = new AtomicReference<>();
        TenantTaskDecorator.platform("system:scheduler")
                .decorate(() -> seen.set(TenantContext.current().orElse(null))).run();
        assertEquals(Scope.PLATFORM, seen.get().scope());
        assertEquals("system:scheduler", seen.get().actor());
        assertTrue(TenantContext.current().isEmpty());
    }

    @Test
    void runnerBindsEachActiveCompanyInTurnAndRestoresThePreviousBinding() {
        when(companyRepository.findAll()).thenReturn(List.of(
                company(BDK, "CMP-BDK-001", true), company(ADR, "CMP-ADR-001", false)));
        TenantRunner runner = new TenantRunner(companyRepository, registry);
        Binding outer = new Binding(null, Scope.PLATFORM, "system:scheduler", null, null);
        TenantContext.bind(outer);

        List<UUID> bound = new ArrayList<>();
        runner.forEachTenant("job:test", c -> bound.add(TenantContext.current().orElseThrow().tenantId()));

        assertEquals(List.of(BDK), bound);                 // the inactive company is skipped
        assertEquals(outer, TenantContext.current().orElseThrow());
    }

    @Test
    void oneCompanyFailingDoesNotStopTheOthers() {
        TenantRunner runner = new TenantRunner(companyRepository, registry);
        List<UUID> done = new ArrayList<>();
        runner.forEachTenant("job:test", c -> {
            if (c.getId().equals(BDK)) {
                throw new IllegalStateException("boom");
            }
            done.add(c.getId());
        });
        assertEquals(List.of(ADR), done);
        assertTrue(TenantContext.current().isEmpty());
    }

    @Test
    void recordsAreHandledOnceEachUnderTheirOwnCompany() {
        TenantRunner runner = new TenantRunner(companyRepository, registry);
        List<String> handled = new ArrayList<>();
        runner.forEachByCompany("job:test",
                List.of("cmp-bdk-001:a", "CMP-ADR-001:b", "CMP-BDK-001:c", "CMP-XXX-001:d", ":e"),
                record -> record.substring(0, record.indexOf(':')),
                record -> handled.add(record.substring(record.indexOf(':') + 1) + "@"
                        + TenantContext.current().orElseThrow().tenantId()));

        // unknown and missing companies are skipped, never handled under another company
        assertEquals(List.of("a@" + BDK, "c@" + BDK, "b@" + ADR), handled);
        assertTrue(TenantContext.current().isEmpty());
    }

    @Test
    void oneCompanyFailingDoesNotStopTheOthersRecords() {
        TenantRunner runner = new TenantRunner(companyRepository, registry);
        List<UUID> handled = new ArrayList<>();
        runner.forEachByTenantId("job:test", List.of(BDK, ADR), id -> id, id -> {
            if (id.equals(BDK)) {
                throw new IllegalStateException("boom");
            }
            handled.add(id);
        });
        assertEquals(List.of(ADR), handled);
    }

    @Test
    void ownPoolWorkRunsForTheNamedCompanyOrThePlatform() {
        AtomicReference<Binding> seen = new AtomicReference<>();
        TenantContext.bind(new Binding(BDK, Scope.TENANT, "caller", null, null));

        TenantTaskDecorator.forCompany("CMP-ADR-001", "job:cleanup",
                () -> seen.set(TenantContext.current().orElse(null))).run();
        assertEquals(ADR, seen.get().tenantId());

        TenantTaskDecorator.asPlatform("system:relay", () -> seen.set(TenantContext.current().orElse(null))).run();
        assertEquals(Scope.PLATFORM, seen.get().scope());
        assertNull(seen.get().tenantId());

        assertEquals(BDK, TenantContext.current().orElseThrow().tenantId());   // the submitter keeps its own
    }

    @Test
    void bindingModeRejectsAnUnknownValue() {
        assertEquals(TenantBindingMode.LOG, TenantBindingMode.parse(" log "));
        assertThrows(IllegalStateException.class, () -> TenantBindingMode.parse("strict"));
    }

    @Test
    void unboundOriginsCollapseRecordIds() {
        assertEquals("/api/customers/{id}/notes", TenantBindingMonitor.collapseIds("/api/customers/42/notes"));
        assertEquals("/api/payments/{id}",
                TenantBindingMonitor.collapseIds("/api/payments/3f2a1b4c-0000-4000-8000-123456789abc"));
    }
}
