package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.radius.service.RadiusTenantResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 10-11 Nov 2026: a purchase booked to another company than its router's was invisible to the
 * ingest (records are read under the router's company), so its first sign-in went unrecorded and
 * it ended at the sign-in deadline while the customer was online. Such a record is now tried
 * again under the purchase's company.
 */
class RadAcctIngestCompanyFallbackTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final HotspotSessionService sessions = mock(HotspotSessionService.class);
    private final RadiusTenantResolver resolver = mock(RadiusTenantResolver.class);
    private final RadAcctIngestService ingest = new RadAcctIngestService(jdbc, sessions, resolver);
    private final UUID routerCompany = UUID.randomUUID();
    private final UUID purchaseCompany = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        when(jdbc.queryForObject(eq("SELECT pg_try_advisory_lock(?)"), eq(Boolean.class), anyLong())).thenReturn(true);
        when(jdbc.queryForObject(anyString(), eq(String.class), eq("radacct.ingest.watermark")))
                .thenReturn("2026-11-11T05:00:00|1");
        ResultSet rs = mock(ResultSet.class);
        LocalDateTime now = LocalDateTime.now();
        when(rs.getLong("radacctid")).thenReturn(148312L);
        when(rs.getString("username")).thenReturn("D6:A7:59:80:E4:72");
        when(rs.getString("acctsessionid")).thenReturn("81a00001");
        when(rs.getString("callingstationid")).thenReturn("D6:A7:59:80:E4:72");
        when(rs.getObject(eq("acctstarttime"), eq(LocalDateTime.class))).thenReturn(now.minusMinutes(1));
        when(rs.getObject(eq("acctupdatetime"), eq(LocalDateTime.class))).thenReturn(now);
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenAnswer(inv -> {
            RowMapper<Object> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        when(resolver.forRadacctRow(anyLong(), any(), any())).thenReturn(routerCompany);
        when(resolver.call(any(), anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
    }

    @Test
    void aRecordWithNoPurchaseUnderTheRouterCompanyIsTriedUnderThePurchaseCompany() {
        when(resolver.forHotspotPurchase(any(), any())).thenReturn(purchaseCompany);
        doThrow(new ApiException("Hotspot session not found for voucher", HttpStatus.NOT_FOUND))
                .doNothing()
                .when(sessions).handleRadiusAccounting(any(HotspotAccountingRequest.class));

        ingest.ingestRadacct();

        verify(resolver).call(eq(purchaseCompany), anyString(), any(Supplier.class));
        verify(sessions, times(2)).handleRadiusAccounting(any(HotspotAccountingRequest.class));
    }

    @Test
    void aRecordThatMatchesUnderTheRouterCompanyIsAppliedOnce() {
        doNothing().when(sessions).handleRadiusAccounting(any(HotspotAccountingRequest.class));

        ingest.ingestRadacct();

        verify(sessions, times(1)).handleRadiusAccounting(any(HotspotAccountingRequest.class));
        verify(resolver, never()).forHotspotPurchase(any(), any());
    }

    @Test
    void noSecondTryWhenThePurchaseCompanyIsTheRouterCompany() {
        when(resolver.forHotspotPurchase(any(), any())).thenReturn(routerCompany);
        doThrow(new ApiException("Hotspot session not found for voucher", HttpStatus.NOT_FOUND))
                .when(sessions).handleRadiusAccounting(any(HotspotAccountingRequest.class));

        ingest.ingestRadacct();

        verify(sessions, times(1)).handleRadiusAccounting(any(HotspotAccountingRequest.class));
    }
}
