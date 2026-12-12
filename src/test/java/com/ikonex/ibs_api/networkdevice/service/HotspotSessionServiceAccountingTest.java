package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.DeviceMacHistoryRepository;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.RouterCredentialService;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.systemsetup.service.NetPackageGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regression coverage for the §18.2 "0 B / lost contact" data-loss path.
 *
 * The NAS emits accounting usernames that are not 12-hex MACs (e.g. "1F9D6236").
 * MacUtils.normalize threw on those, so resolution never reached the calling station
 * id, the row was swallowed at debug, and the ingest watermark advanced past it.
 */
class HotspotSessionServiceAccountingTest {

    private static final String SESSION_MAC = "26:76:05:86:C8:34";

    private HotspotSessionRepository sessionRepository;
    private HotspotSessionService service;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(HotspotSessionRepository.class);
        service = new HotspotSessionService(
                sessionRepository,
                mock(DeviceMacHistoryRepository.class),
                mock(NetworkDeviceRepository.class),
                mock(RouterCredentialService.class),
                mock(MikrotikClient.class),
                mock(NetPackageRepository.class),
                mock(MpesaService.class),
                mock(HotspotRadiusService.class),
                mock(TriggerPaymentRepository.class),
                mock(NetPackageGuard.class),
                mock(VoucherIdempotencyService.class),
                mock(ScopedQueryService.class));
    }

    private HotspotSession session() {
        HotspotSession session = new HotspotSession();
        session.setVoucherCode("VOUCHER1");
        session.setMacAddress(SESSION_MAC);
        session.setSessionStatus("ACTIVE");
        session.setExpiresAt(LocalDateTime.now().plusHours(1));
        return session;
    }

    private HotspotAccountingRequest request(String username, String callingStationId) {
        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername(username);
        request.setCallingStationId(callingStationId);
        request.setAcctInputOctets(1_048_576L);
        request.setAcctOutputOctets(2_097_152L);
        request.setAcctStatusType("Interim-Update");
        return request;
    }

    @Test
    void nonHexAccountingUsernameResolvesViaCallingStationIdAndWritesByteCounters() {
        HotspotSession session = session();
        when(sessionRepository.findSessionsByAccountingIdentifier(anyString(), isNull()))
                .thenReturn(List.of());
        when(sessionRepository.findActiveSessionsByMacAddress(anyString()))
                .thenReturn(List.of(session));

        service.handleRadiusAccounting(request("1F9D6236", "26760886C834"));

        assertEquals(1_048_576L, session.getDataUploadedBytes());
        assertEquals(2_097_152L, session.getDataDownloadedBytes());
        verify(sessionRepository).save(session);
    }

    @Test
    void unresolvableUsernameAndCallingStationIdStillThrowsNotFound() {
        when(sessionRepository.findSessionsByAccountingIdentifier(anyString(), isNull()))
                .thenReturn(List.of());
        when(sessionRepository.findActiveSessionsByMacAddress(anyString()))
                .thenReturn(List.of());

        ApiException ex = assertThrows(ApiException.class,
                () -> service.handleRadiusAccounting(request("1F9D6236", null)));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void malformedCallingStationIdDoesNotDiscardByteCounters() {
        HotspotSession session = session();
        when(sessionRepository.findSessionsByAccountingIdentifier(anyString(), any()))
                .thenReturn(List.of(session));

        service.handleRadiusAccounting(request("VOUCHER1", "not-a-mac"));

        assertEquals(1_048_576L, session.getDataUploadedBytes());
        assertEquals(2_097_152L, session.getDataDownloadedBytes());
        assertEquals(SESSION_MAC, session.getMacAddress(),
                "an unparseable calling station id must not overwrite the stored MAC");
    }

    @Test
    void blankCallingStationIdLeavesStoredMacUntouched() {
        HotspotSession session = session();
        when(sessionRepository.findSessionsByAccountingIdentifier(anyString(), any()))
                .thenReturn(List.of(session));

        service.handleRadiusAccounting(request("VOUCHER1", "   "));

        assertEquals(SESSION_MAC, session.getMacAddress());
    }

    @Test
    void resolvableVoucherUsernameDoesNotIssueTheCallingStationRetryQuery() {
        HotspotSession session = session();
        when(sessionRepository.findSessionsByAccountingIdentifier(anyString(), any()))
                .thenReturn(List.of(session));

        service.handleRadiusAccounting(request("VOUCHER1", "26760886C834"));

        verify(sessionRepository, never()).findActiveSessionsByMacAddress(anyString());
    }

    @Test
    void noByteCountersInRequestLeavesStoredCountersUntouched() {
        HotspotSession session = session();
        session.setDataUploadedBytes(7L);
        session.setDataDownloadedBytes(9L);
        when(sessionRepository.findSessionsByAccountingIdentifier(anyString(), any()))
                .thenReturn(List.of(session));

        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername("VOUCHER1");
        request.setCallingStationId("26760886C834");
        request.setAcctStatusType("Start");

        service.handleRadiusAccounting(request);

        assertEquals(7L, session.getDataUploadedBytes());
        assertEquals(9L, session.getDataDownloadedBytes());
        assertNull(session.getIpAddress());
    }

    /**
     * A MAC is not a unique user: it roams across subscribers and across tenants' hotspots.
     * The fallback therefore looks ONLY at ACTIVE sessions -- the repository method itself
     * carries the filter, so a late or replayed Stop cannot flip a stale session from another
     * subscriber or another company to DISCONNECTED.
     */
    @Test
    void theMacFallbackUsesAnActiveOnlyLookup() {
        when(sessionRepository.findSessionsByAccountingIdentifier(anyString(), isNull()))
                .thenReturn(List.of());
        when(sessionRepository.findActiveSessionsByMacAddress(anyString()))
                .thenReturn(List.of(session()));

        service.handleRadiusAccounting(request("1F9D6236", "26760886C834"));

        verify(sessionRepository).findActiveSessionsByMacAddress("26:76:08:86:C8:34");
        verify(sessionRepository, never()).findSessionsByAccountingIdentifier(isNull(), anyString());
    }

    @Test
    void aMacWithNoActiveSessionYieldsNotFoundRatherThanAStaleMatch() {
        when(sessionRepository.findSessionsByAccountingIdentifier(anyString(), isNull()))
                .thenReturn(List.of());
        // The MAC belongs only to a finished session; the ACTIVE-only query returns nothing.
        when(sessionRepository.findActiveSessionsByMacAddress(anyString())).thenReturn(List.of());

        ApiException ex = assertThrows(ApiException.class,
                () -> service.handleRadiusAccounting(request("1F9D6236", "26760886C834")));

        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus(),
                "failing to find a session is safe; attaching bytes to the wrong one is not");
        verify(sessionRepository, never()).save(any());
    }
}
