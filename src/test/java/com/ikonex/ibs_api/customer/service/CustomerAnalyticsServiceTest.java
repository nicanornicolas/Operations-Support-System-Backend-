package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.ActivityHeatmapPoint;
import com.ikonex.ibs_api.customer.dto.PeakHourDensity;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Date;
import java.sql.ResultSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Track 3 — RADIUS accounting aggregates: 64-bit octet mapping (gigawords × 2³² +
 * octets is enforced in SQL, verified by SQL capture), tier thresholds, ISO day
 * mapping for the 7×24 grid, and the username resolution fallback chain.
 */
class CustomerAnalyticsServiceTest {

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final PppoeAccountRepository pppoeAccountRepository = mock(PppoeAccountRepository.class);
    private final CustomerUserRepository customerUserRepository = mock(CustomerUserRepository.class);

    private CustomerAnalyticsService service() {
        return new CustomerAnalyticsService(jdbcTemplate, pppoeAccountRepository, customerUserRepository);
    }

    @Test
    void heatmapRowMapperMaps64BitColumnsAndTiers() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getDate("session_date")).thenReturn(Date.valueOf("2026-09-15"));
        when(rs.getLong("upload_bytes")).thenReturn(2_000_000_000L);
        when(rs.getLong("download_bytes")).thenReturn(1_000_000_000L);

        ActivityHeatmapPoint point = service().activityHeatmapRowMapper().mapRow(rs, 0);

        assertNotNull(point);
        assertEquals(java.time.LocalDate.of(2026, 9, 15), point.getDate());
        assertEquals(2_000_000_000L, point.getUploadBytes());
        assertEquals(1_000_000_000L, point.getDownloadBytes());
        assertEquals(3_000_000_000L, point.getTotalBytes());
        assertEquals(2, point.getActivityLevel());
    }

    @Test
    void tierThresholdsMapToZeroThroughFour() {
        assertEquals(0, CustomerAnalyticsService.tierForTotalBytes(0));
        assertEquals(0, CustomerAnalyticsService.tierForTotalBytes(-5));
        assertEquals(1, CustomerAnalyticsService.tierForTotalBytes(1_000_000_000L));
        assertEquals(2, CustomerAnalyticsService.tierForTotalBytes(5_000_000_000L));
        assertEquals(3, CustomerAnalyticsService.tierForTotalBytes(10_000_000_000L));
        assertEquals(4, CustomerAnalyticsService.tierForTotalBytes(10_000_000_001L));
    }

    @Test
    void peakHourRowMapperMapsIsoDayAndHour() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("day_of_week")).thenReturn(2);
        when(rs.getInt("hour_of_day")).thenReturn(19);
        when(rs.getLong("total_bytes")).thenReturn(500_000_000L);
        when(rs.getLong("session_count")).thenReturn(4L);

        PeakHourDensity cell = service().peakHourRowMapper().mapRow(rs, 0);

        assertEquals(2, cell.getDayOfWeek());
        assertEquals(19, cell.getHourOfDay());
        assertEquals(500_000_000L, cell.getTotalBytes());
        assertEquals(4L, cell.getSessionCount());
        assertEquals(0, cell.getIntensity());
    }

    @Test
    void heatmapQueryUses64BitExpressionAndResolvedUsernames() {
        when(pppoeAccountRepository.findByCustomerIdxno(7L)).thenReturn(List.of(account("nas-user-1")));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(ActivityHeatmapPoint.builder().build()));

        List<ActivityHeatmapPoint> result = service().get365DayActivityHeatmap(7L);

        assertEquals(1, result.size());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(sql.capture(), any(RowMapper.class), params.capture());
        String captured = sql.getValue().toUpperCase();
        assertTrue(captured.contains("ACCTINPUTGIGAWORDS"));
        assertTrue(captured.contains("ACCTOUTPUTGIGAWORDS"));
        assertTrue(captured.contains("4294967296"));
        assertTrue(captured.contains("INTERVAL '365 DAYS'"));
        assertEquals(List.of("nas-user-1"), List.of(params.getValue()));
    }

    @Test
    void fallsBackToCustomerUserUsernameWhenNoPppoeAccounts() {
        when(pppoeAccountRepository.findByCustomerIdxno(7L)).thenReturn(List.of());
        CustomerUser user = CustomerUser.builder().idxno(7L).username("hotspot-billing-user").build();
        when(customerUserRepository.findById(7L)).thenReturn(java.util.Optional.of(user));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        service().getPeakUsageHours(7L);

        ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), params.capture());
        assertEquals(List.of("hotspot-billing-user"), List.of(params.getValue()));
    }

    @Test
    void emptyUsernamesReturnEmptyWithoutQuerying() {
        when(pppoeAccountRepository.findByCustomerIdxno(7L)).thenReturn(List.of());
        when(customerUserRepository.findById(7L)).thenReturn(java.util.Optional.empty());

        List<ActivityHeatmapPoint> heatmap = service().get365DayActivityHeatmap(7L);
        List<PeakHourDensity> peaks = service().getPeakUsageHours(7L);

        assertTrue(heatmap.isEmpty());
        assertTrue(peaks.isEmpty());
        verify(jdbcTemplate, never()).query(anyString(), any(RowMapper.class), any(Object[].class));
    }

    @Test
    void peakHourIntensityIsScaledAgainstBusiestCell() {
        PeakHourDensity busy = PeakHourDensity.builder().dayOfWeek(1).hourOfDay(19).totalBytes(1_000_000_000L).build();
        PeakHourDensity half = PeakHourDensity.builder().dayOfWeek(1).hourOfDay(12).totalBytes(500_000_000L).build();
        PeakHourDensity quiet = PeakHourDensity.builder().dayOfWeek(5).hourOfDay(4).totalBytes(41_000_000L).build();
        when(pppoeAccountRepository.findByCustomerIdxno(7L)).thenReturn(List.of(account("nas-user-1")));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of(busy, half, quiet));

        List<PeakHourDensity> result = service().getPeakUsageHours(7L);

        assertEquals(4, result.get(0).getIntensity());
        assertEquals(2, result.get(1).getIntensity());
        assertEquals(0, result.get(2).getIntensity());
    }

    private static PppoeAccount account(String username) {
        return PppoeAccount.builder().username(username).build();
    }
}