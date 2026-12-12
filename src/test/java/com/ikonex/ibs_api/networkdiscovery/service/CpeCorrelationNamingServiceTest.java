package com.ikonex.ibs_api.networkdiscovery.service;

import com.ikonex.ibs_api.network.infrastructure.service.RouterNamingService;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Track 2 (P1) — correlated CPE rows must inherit the terminating NAS's
 * company_id so the physical edge stays ring-fenced to its tenant.
 */
class CpeCorrelationNamingServiceTest {

    private final NetworkRouterRepository routerRepository = mock(NetworkRouterRepository.class);
    private final RouterNamingService routerNamingService = mock(RouterNamingService.class);
    private final CpeCorrelationNamingService service =
            new CpeCorrelationNamingService(routerRepository, routerNamingService, mock(JdbcTemplate.class),
                    com.ikonex.ibs_api.platform.tenancy.TestTenantRunners.of());

    @Test
    void newCpeRowInheritsNasCompanyId() {
        when(routerRepository.findByCpeMacAddress("AA:BB:CC:11:22:33")).thenReturn(Optional.empty());
        when(routerRepository.findByMacAddress("AA:BB:CC:11:22:33")).thenReturn(Optional.empty());
        when(routerRepository.findByParentMikrotikIdAndRouterRole(500L, "CPE")).thenReturn(List.of());
        when(routerNamingService.generateCpeAssetCode(eq("EDGE-001"), any())).thenReturn("CPE-EDGE-001-A");

        service.upsertCpe(session("CMP-BDK-001"), "AA:BB:CC:11:22:33");

        ArgumentCaptor<NetworkRouter> captor = ArgumentCaptor.forClass(NetworkRouter.class);
        verify(routerRepository).save(captor.capture());
        NetworkRouter saved = captor.getValue();
        assertEquals("CMP-BDK-001", saved.getCompanyId());
        assertEquals("CPE", saved.getRouterRole());
    }

    @Test
    void existingCpeRowGetsMissingCompanyIdBackfilled() {
        NetworkRouter existing = NetworkRouter.builder()
                .idxno(1L)
                .name("CPE-LEGACY")
                .cpeMacAddress("AA:BB:CC:11:22:33")
                .companyId(null)
                .build();
        when(routerRepository.findByCpeMacAddress("AA:BB:CC:11:22:33")).thenReturn(Optional.of(existing));

        service.upsertCpe(session("CMP-ADR-001"), "AA:BB:CC:11:22:33");

        ArgumentCaptor<NetworkRouter> captor = ArgumentCaptor.forClass(NetworkRouter.class);
        verify(routerRepository).save(captor.capture());
        assertEquals("CMP-ADR-001", captor.getValue().getCompanyId());
    }

    @Test
    void existingCompanyIsNotOverwritten() {
        NetworkRouter existing = NetworkRouter.builder()
                .idxno(2L)
                .name("CPE-KEPT")
                .cpeMacAddress("AA:BB:CC:44:55:66")
                .companyId("CMP-BSM-001")
                .build();
        when(routerRepository.findByCpeMacAddress("AA:BB:CC:44:55:66")).thenReturn(Optional.of(existing));

        service.upsertCpe(session("CMP-ADR-001"), "AA:BB:CC:44:55:66");

        ArgumentCaptor<NetworkRouter> captor = ArgumentCaptor.forClass(NetworkRouter.class);
        verify(routerRepository).save(captor.capture());
        assertEquals("CMP-BSM-001", captor.getValue().getCompanyId());
    }

    @Test
    void nullNasCompanyBecomesNullColumn() {
        when(routerRepository.findByCpeMacAddress("AA:BB:CC:00:00:01")).thenReturn(Optional.empty());
        when(routerRepository.findByMacAddress("AA:BB:CC:00:00:01")).thenReturn(Optional.empty());
        when(routerRepository.findByParentMikrotikIdAndRouterRole(9L, "CPE")).thenReturn(List.of());
        when(routerNamingService.generateCpeAssetCode(eq("EDGE-9"), any())).thenReturn("CPE-EDGE-9-A");

        service.upsertCpe(session(null), "AA:BB:CC:00:00:01");

        ArgumentCaptor<NetworkRouter> captor = ArgumentCaptor.forClass(NetworkRouter.class);
        verify(routerRepository).save(captor.capture());
        assertNull(captor.getValue().getCompanyId());
    }

    private static Map<String, Object> session(String nasCompanyId) {
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("pppoe_user", "sub-0001");
        row.put("cpe_ip", "10.8.9.42");
        row.put("nas_id", nasCompanyId == null ? 9L : 500L);
        row.put("nas_name", nasCompanyId == null ? "EDGE-9" : "EDGE-001");
        row.put("nas_company_id", nasCompanyId);
        row.put("bound_customer_id", null);
        return row;
    }
}