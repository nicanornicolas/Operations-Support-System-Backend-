package com.ikonex.ibs_api.network.ipam;

import com.ikonex.ibs_api.network.ipam.controller.IpMappingController;
import com.ikonex.ibs_api.network.ipam.dto.IpMappingResponse;
import com.ikonex.ibs_api.network.ipam.service.NetworkIpPoolService;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class IpMappingControllerTest {

    @Test
    @DisplayName("getIpMappings maps enriched SQL columns into IpMappingResponse DTO")
    void testGetIpMappingsMapsEnrichedFields() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);

        List<IpMappingResponse> rows = new ArrayList<>();
        rows.add(IpMappingResponse.builder()
                .ipAddress("10.50.50.99")
                .macAddress("AA:BB:CC:DD:EE:99")
                .username("AA:BB:CC:DD:EE:99")
                .serviceType("HOTSPOT")
                .stationName("Mombasa Central")
                .routerName("RTR-TEST-01")
                .status("ONLINE")
                .lastSeen(LocalDateTime.of(2026, 9, 22, 6, 0))
                .subscriberPhone("254799999999")
                .voucher("TESTVOUCH1")
                .mpesaReceipt("MPESATEST99")
                .expiresAt(LocalDateTime.of(2026, 9, 22, 9, 0))
                .nasIp("10.8.1.5")
                .bytesIn(777265L)
                .bytesOut(6228594L)
                .build());

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(rows);
        when(jdbcTemplate.queryForObject(anyString(), any(Class.class), any(Object[].class)))
                .thenReturn(1L);

        NetworkIpPoolService ipPoolService = mock(NetworkIpPoolService.class);
        IpMappingController controller = new IpMappingController(jdbcTemplate, ipPoolService,
                mock(com.ikonex.ibs_api.security.service.ScopedQueryService.class));
        var response = controller.getIpMappings(null, "10.50.50.99", Pageable.ofSize(10));

        assertNotNull(response);
        assertTrue(response.getBody().isSuccess());
        Page<IpMappingResponse> page = response.getBody().getData();
        assertFalse(page.getContent().isEmpty());

        IpMappingResponse item = page.getContent().get(0);
        assertEquals("10.50.50.99", item.getIpAddress());
        assertEquals("AA:BB:CC:DD:EE:99", item.getMacAddress());
        assertEquals("AA:BB:CC:DD:EE:99", item.getUsername(), "Username must remain the RADIUS username, not the phone");
        assertEquals("RTR-TEST-01", item.getRouterName(), "Router name must resolve from network_device.name");
        assertEquals("Mombasa Central", item.getStationName(), "Station name must resolve from network_device.site");
        assertEquals("254799999999", item.getSubscriberPhone(), "Phone must resolve from hotspot_session.client_phone");
        assertEquals("MPESATEST99", item.getMpesaReceipt());
        assertEquals("TESTVOUCH1", item.getVoucher());
        assertEquals("10.8.1.5", item.getNasIp());
        assertEquals(777265L, item.getBytesIn());
        assertEquals(6228594L, item.getBytesOut());
        assertEquals("ONLINE", item.getStatus());
    }

    @Test
    @DisplayName("getIpMappings returns empty page when no results")
    void testGetIpMappingsReturnsEmptyPage() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForObject(anyString(), any(Class.class), any(Object[].class)))
                .thenReturn(0L);

        NetworkIpPoolService ipPoolService = mock(NetworkIpPoolService.class);
        IpMappingController controller = new IpMappingController(jdbcTemplate, ipPoolService,
                mock(com.ikonex.ibs_api.security.service.ScopedQueryService.class));
        var response = controller.getIpMappings(null, null, Pageable.ofSize(10));

        assertNotNull(response);
        assertTrue(response.getBody().isSuccess());
        assertTrue(response.getBody().getData().getContent().isEmpty());
    }

    @Test
    @DisplayName("getIpMappings filters by the caller's company scope")
    void testGetIpMappingsAppliesCompanyScope() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForObject(anyString(), any(Class.class), any(Object[].class)))
                .thenReturn(0L);
        ScopedQueryService scope = mock(ScopedQueryService.class);
        when(scope.resolveEffectiveCompanyScope(null)).thenReturn("CMP-ADR-001");

        new IpMappingController(jdbcTemplate, mock(NetworkIpPoolService.class), scope)
                .getIpMappings(null, null, Pageable.ofSize(10));

        verify(jdbcTemplate).query(contains("COALESCE(hs.company_id, pa.company_id, nd.company_id)"),
                any(RowMapper.class), eq(null), eq(null), eq("CMP-ADR-001"), eq("CMP-ADR-001"), eq(10), eq(0L));
    }

    /**
     * The status in the other two tests is a hardcoded fixture value -- JdbcTemplate is
     * mocked, so the CASE expression never runs. Assert on the SQL text instead: a
     * negative acctinterval fed straight into MAKE_INTERVAL(secs => 3 * acctinterval)
     * produces a future-pointing window and makes every affected session read as LOST,
     * which is the §18.2 symptom. The guard must be present in the statement.
     */
    @Test
    @DisplayName("the liveness expression guards against non-positive acctinterval")
    void testLivenessExpressionGuardsNonPositiveAcctInterval() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(new ArrayList<>());
        when(jdbcTemplate.queryForObject(anyString(), any(Class.class), any(Object[].class)))
                .thenReturn(0L);

        new IpMappingController(jdbcTemplate, mock(NetworkIpPoolService.class), mock(ScopedQueryService.class))
                .getIpMappings(null, null, Pageable.ofSize(10));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), any(Object[].class));

        assertTrue(sql.getValue().contains(
                        "CASE WHEN COALESCE(ra.acctinterval, 0) <= 0 THEN NULL ELSE ra.acctinterval END"),
                "a negative acctinterval must be nulled before it reaches MAKE_INTERVAL, "
                        + "otherwise the liveness window points into the future and reads as LOST");
        assertTrue(sql.getValue().contains("COALESCE(NULLIF("),
                "a null acctinterval must fall back to the 300s default");
    }
}
