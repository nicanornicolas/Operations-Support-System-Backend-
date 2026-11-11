package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.network.infrastructure.service.EdgeRouterRemovalService;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Owner, 2026-11-11: a company is deleted when nothing refers to it, retired otherwise. */
class CompanyRemovalServiceTest {

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final NetworkDeviceRepository devices = mock(NetworkDeviceRepository.class);
    private final NetworkDeviceService deviceService = mock(NetworkDeviceService.class);
    private final NetworkRouterRepository routers = mock(NetworkRouterRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private CompanyRemovalService service;
    private Company company;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new CompanyRemovalService(companies, devices, deviceService, routers,
                mock(EdgeRouterRemovalService.class), jdbc, tx);
        company = new Company();
        company.setId(UUID.randomUUID());
        company.setCode("CMP-TST-002");
        company.setName("Test Two");
        company.setIsActive(true);
        when(companies.findByCode("CMP-TST-002")).thenReturn(Optional.of(company));
        when(jdbc.query(eq("SELECT entity_type FROM companies WHERE id = ?"), any(RowMapper.class), eq(company.getId())))
                .thenReturn(List.of("COMPANY"));
        when(routers.findByCompanyId("CMP-TST-002")).thenReturn(List.of());
        when(devices.findByCompanyIdIgnoreCase("CMP-TST-002")).thenReturn(List.of());
    }

    @Test
    void aCompanyNothingRefersToIsDeleted() {
        when(jdbc.update(eq("DELETE FROM companies WHERE id = ?"), eq(company.getId()))).thenReturn(1);

        CompanyRemovalService.Outcome outcome = service.remove("CMP-TST-002");

        assertThat(outcome.deleted()).isTrue();
        verify(jdbc).update("DELETE FROM tenant_settings WHERE tenant_id = ?", company.getId());
        assertThat(company.getIsActive()).isTrue(); // not touched: the row is gone
    }

    @Test
    void aCompanyWithRecordsIsRetiredAndItsRoutersGoThroughTheRouterRule() {
        when(jdbc.update(eq("DELETE FROM companies WHERE id = ?"), eq(company.getId())))
                .thenThrow(new DataIntegrityViolationException("account_postings_tenant_id_fkey"));
        NetworkDevice live = new NetworkDevice();
        live.setId(65L);
        live.setName("BEDAK - KONA MBAYA");
        live.setActive(true);
        NetworkDevice pppoe = new NetworkDevice();
        pppoe.setId(66L);
        pppoe.setName("BEDAK-UJAMAA 1");
        pppoe.setActive(true);
        when(devices.findByCompanyIdIgnoreCase("CMP-TST-002")).thenReturn(List.of(live, pppoe));
        when(deviceService.deleteDevice(65L)).thenReturn(Map.of("retired", true));
        when(deviceService.deleteDevice(66L)).thenThrow(new ApiException("3 PPPoE account(s) are homed on this router", HttpStatus.CONFLICT));

        CompanyRemovalService.Outcome outcome = service.remove("CMP-TST-002");

        assertThat(outcome.deleted()).isFalse();
        assertThat(company.getIsActive()).isFalse();
        assertThat(outcome.routersRetired()).isEqualTo(1);
        assertThat(outcome.routersKept()).singleElement().asString().contains("BEDAK-UJAMAA 1", "PPPoE");
    }

    @Test
    void thePlatformsOwnEntityCannotBeRemoved() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(company.getId()))).thenReturn(List.of("PLATFORM_ENTITY"));

        assertThatThrownBy(() -> service.remove("CMP-TST-002")).isInstanceOf(ApiException.class)
                .hasMessageContaining("platform");
        verify(jdbc, never()).update(eq("DELETE FROM companies WHERE id = ?"), any(Object.class));
    }
}
