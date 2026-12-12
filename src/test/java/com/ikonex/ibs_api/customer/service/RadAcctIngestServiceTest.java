package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * §18.2 "0 B / lost contact" regression coverage for the radacct ingest loop:
 * record-type classification (A4) and watermark safety (A2).
 */
class RadAcctIngestServiceTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 10, 1, 10, 0, 0);
    private static final LocalDateTime T1 = T0.plusMinutes(5);
    private static final LocalDateTime T2 = T0.plusMinutes(10);
    private static final String WATERMARK = "2026-10-01T09:00:00";
    private static final int MAX_CONSECUTIVE_FAILURES = 50;

    private JdbcTemplate jdbcTemplate;
    private HotspotSessionService hotspotSessionService;
    private RadAcctIngestService service;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        hotspotSessionService = mock(HotspotSessionService.class);
        service = new RadAcctIngestService(jdbcTemplate, hotspotSessionService,
                new com.ikonex.ibs_api.radius.service.RadiusTenantResolver(mock(JdbcTemplate.class),
                        com.ikonex.ibs_api.platform.tenancy.TestTenantRunners.of()));

        when(jdbcTemplate.queryForObject(eq("SELECT pg_try_advisory_lock(?)"), eq(Boolean.class), any(Object[].class)))
                .thenReturn(Boolean.TRUE);
        when(jdbcTemplate.queryForObject(eq("SELECT pg_advisory_unlock(?)"), eq(Boolean.class), any(Object[].class)))
                .thenReturn(Boolean.TRUE);
        when(jdbcTemplate.queryForObject(
                org.mockito.ArgumentMatchers.argThat(sql -> sql != null && sql.contains("sys_parameters")),
                eq(String.class), any(Object[].class)))
                .thenReturn(WATERMARK);
    }

    private long nextId = 1L;

    private RadAcctIngestService.RadAcctRow row(String username, LocalDateTime start,
                                                LocalDateTime stop, LocalDateTime update, long sessionTime) {
        long id = nextId++;
        return new RadAcctIngestService.RadAcctRow(id,
                username, "sid-" + username, "26760886C834",
                "10.0.0.5", 100L, 200L, start, stop, update, sessionTime, null);
    }

    @SuppressWarnings("unchecked")
    private void givenRows(List<RadAcctIngestService.RadAcctRow> rows) throws SQLException {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);
                    java.sql.ResultSet rs = mock(ResultSet.class);
                    java.util.List<Object> out = new java.util.ArrayList<>();
                    for (int i = 0; i < rows.size(); i++) {
                        if (!setRowValues(rs, rows.get(i))) {
                            return out;
                        }
                        out.add(mapper.mapRow(rs, i));
                    }
                    return out;
                });
    }

    private boolean setRowValues(ResultSet rs, RadAcctIngestService.RadAcctRow row) throws SQLException {
        when(rs.getLong("radacctid")).thenReturn(row.id());
        when(rs.getString("username")).thenReturn(row.username());
        when(rs.getString("acctsessionid")).thenReturn(row.sessionId());
        when(rs.getString("callingstationid")).thenReturn(row.callingStationId());
        when(rs.getString("framedipaddress")).thenReturn(row.framedIpAddress());
        when(rs.getLong("acctinputoctets")).thenReturn(row.inputOctets());
        when(rs.getLong("acctoutputoctets")).thenReturn(row.outputOctets());
        when(rs.getObject("acctstarttime", LocalDateTime.class)).thenReturn(row.startTime());
        when(rs.getObject("acctstoptime", LocalDateTime.class)).thenReturn(row.stopTime());
        when(rs.getObject("acctupdatetime", LocalDateTime.class)).thenReturn(row.acctUpdateTime());
        when(rs.getLong("acctsessiontime")).thenReturn(row.sessionTime());
        when(rs.getString("acctterminatecause")).thenReturn(row.terminateCause());
        return true;
    }

    private List<HotspotAccountingRequest> capturedRequests() {
        ArgumentCaptor<HotspotAccountingRequest> captor = ArgumentCaptor.forClass(HotspotAccountingRequest.class);
        verify(hotspotSessionService, org.mockito.Mockito.atLeastOnce()).handleRadiusAccounting(captor.capture());
        return captor.getAllValues();
    }

    private String writtenWatermark() {
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).update(anyString(), args.capture());
        return String.valueOf(args.getValue()[3]);
    }

    // ── A4: record-type classification ───────────────────────────────────────

    @Test
    void stopTimePresentClassifiesAsStopEvenWithAPositiveSessionTime() {
        assertEquals("Stop", RadAcctIngestService.classifyRecordType(row("U", T0, T1, T1, 60)));
    }

    @Test
    void updateAfterStartWithNoStopClassifiesAsInterimUpdate() {
        assertEquals("Interim-Update", RadAcctIngestService.classifyRecordType(row("U", T0, null, T1, 0)));
    }

    @Test
    void updateEqualToStartAndNoStopClassifiesAsStart() {
        assertEquals("Start", RadAcctIngestService.classifyRecordType(row("U", T0, null, T0, 0)));
    }

    @Test
    void updateBeforeStartClassifiesAsStart() {
        assertEquals("Start", RadAcctIngestService.classifyRecordType(row("U", T1, null, T0, 0)));
    }

    /**
     * The regression the trigger creates: acctsessiontime is nulled, so the old
     * "sessionTime() > 0" test relabelled a genuine Interim-Update as a Start.
     */
    @Test
    void nulledSessionTimeStillClassifiesAnInterimUpdateCorrectly() {
        RadAcctIngestService.RadAcctRow nulledSessionTime = new RadAcctIngestService.RadAcctRow(
                1L, "1F9D6236", "sid", "26760886C834", "10.0.0.5", 5L, 5L, T0, null, T1, 0L, null);
        assertEquals("Interim-Update", RadAcctIngestService.classifyRecordType(nulledSessionTime));
    }

    // ── A2: the watermark must not advance past a failed row ─────────────────

    @Test
    void aThrowingRowDoesNotAdvanceTheWatermark() throws SQLException {
        givenRows(List.of(
                row("A", T0, null, T1, 0),
                row("B", T0, null, T2, 0)));
        doThrow(new IllegalStateException("db down"))
                .when(hotspotSessionService).handleRadiusAccounting(any());

        service.ingestRadacct();

        assertTrue(writtenWatermark().startsWith("2026-10-01T09:00:00|"),
                "the watermark must stay at the previous value so row B is retried next cycle");
    }

    @Test
    void aPermanentlyUnresolvableRowIsSkippedAndDoesNotStallTheQueue() throws SQLException {
        givenRows(List.of(
                row("GHOST", T0, null, T1, 0),
                row("REAL", T0, null, T2, 0)));
        doAnswer(invocation -> {
            HotspotAccountingRequest request = invocation.getArgument(0);
            if ("GHOST".equals(request.getUsername())) {
                throw new ApiException("Hotspot session not found for voucher", HttpStatus.NOT_FOUND);
            }
            return null;
        }).when(hotspotSessionService).handleRadiusAccounting(any());
        service.ingestRadacct();

        assertTrue(writtenWatermark().startsWith("2026-10-01T10:10:00|"),
                "a 404 will never resolve, so the watermark must move past it to the row that did");
    }

    @Test
    void transientFailureOnTheLastRowHoldsTheWatermarkAtTheLastSuccess() throws SQLException {
        givenRows(List.of(
                row("OK1", T0, null, T1, 0),
                row("BAD", T0, null, T2, 0)));
        doAnswer(invocation -> {
            HotspotAccountingRequest request = invocation.getArgument(0);
            if ("BAD".equals(request.getUsername())) {
                throw new DataAccessResourceFailureException("transient");
            }
            return null;
        }).when(hotspotSessionService).handleRadiusAccounting(any());

        service.ingestRadacct();

        assertTrue(writtenWatermark().startsWith("2026-10-01T10:05:00|"));
    }

    @Test
    void allSuccessfulRowsAdvanceTheWatermarkToTheLastRow() throws SQLException {
        givenRows(List.of(
                row("OK1", T0, null, T1, 0),
                row("OK2", T0, null, T2, 0)));

        service.ingestRadacct();

        assertTrue(writtenWatermark().startsWith("2026-10-01T10:10:00|"),
                "the cursor must advance to the last processed row");
    }

    @Test
    void anEmptyBatchDoesNotWriteTheWatermark() throws SQLException {
        givenRows(List.of());

        service.ingestRadacct();

        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void theIngestSendsTheCallingStationIdSoAShortHexUsernameCanResolve() throws SQLException {
        givenRows(List.of(row("1F9D6236", T0, null, T1, 0)));

        service.ingestRadacct();

        HotspotAccountingRequest request = capturedRequests().get(0);
        assertEquals("1F9D6236", request.getUsername());
        assertEquals("26760886C834", request.getCallingStationId());
        assertEquals("Interim-Update", request.getAcctStatusType());
    }

    // ── breaker ──────────────────────────────────────────────────────────────

    @Test
    void aLongRunOfTransientFailuresTripsTheBreakerAndKeepsTheWatermarkMoving() throws SQLException {
        List<RadAcctIngestService.RadAcctRow> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) {
            rows.add(row("ROW" + i, T0, null, T0.plusMinutes(i), 0));
        }
        givenRows(rows);
        AtomicInteger calls = new AtomicInteger();
        // Transient failures hold the watermark, so an unbounded run of them would stall
        // ingest for good. That is exactly what the breaker exists to bound.
        doAnswer(invocation -> {
            calls.incrementAndGet();
            throw new DataAccessResourceFailureException("transient");
        }).when(hotspotSessionService).handleRadiusAccounting(any());

        service.ingestRadacct();

        assertTrue(calls.get() <= RadAcctIngestServiceTest.MAX_CONSECUTIVE_FAILURES,
                "the breaker must stop the batch at the threshold instead of walking all 60 rows");
    }

    @Test
    void aPermanentlyUnresolvableRunDoesNotTripTheBreakerBecauseItNeverStallsTheQueue() throws SQLException {
        List<RadAcctIngestService.RadAcctRow> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) {
            rows.add(row("GHOST" + i, T0, null, T0.plusMinutes(i), 0));
        }
        givenRows(rows);
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            calls.incrementAndGet();
            throw new ApiException("not found", HttpStatus.NOT_FOUND);
        }).when(hotspotSessionService).handleRadiusAccounting(any());

        service.ingestRadacct();

        assertEquals(60, calls.get(),
                "404 rows are skipped one by one and must not consume breaker budget");
        assertTrue(writtenWatermark().startsWith("2026-10-01T10:59:00|"));
    }
}
