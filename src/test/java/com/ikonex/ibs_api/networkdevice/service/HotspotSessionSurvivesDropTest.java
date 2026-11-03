package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.networkdevice.dto.ReconnectResponse;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.util.RouterCredentialService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A router Stop (Wi-Fi drop, phone asleep, the Accounting-On a router sends after a power cut)
 * must not end a paid session, and a late accounting record must not bring back one that a
 * person ended. 2026-11-03: customers cut off this way paid again.
 */
class HotspotSessionSurvivesDropTest {

    private static final String MAC = "16:53:38:9A:EA:12";

    private final HotspotSessionRepository sessions = mock(HotspotSessionRepository.class);
    private final HotspotRadiusService radius = mock(HotspotRadiusService.class);
    private final MikrotikClient mikrotikClient = mock(MikrotikClient.class);
    private final RouterCredentialService credentials = mock(RouterCredentialService.class);

    private HotspotSessionService service() throws Exception {
        Constructor<?> constructor = Arrays.stream(HotspotSessionService.class.getConstructors())
                .max((a, b) -> Integer.compare(a.getParameterCount(), b.getParameterCount()))
                .orElseThrow();
        Object[] args = Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == HotspotSessionRepository.class ? sessions
                        : type == HotspotRadiusService.class ? radius
                        : type == MikrotikClient.class ? mikrotikClient
                        : type == RouterCredentialService.class ? credentials
                        : mock(type))
                .toArray();
        return (HotspotSessionService) constructor.newInstance(args);
    }

    private static HotspotSession session(String status, LocalDateTime expiresAt) {
        NetworkDevice router = new NetworkDevice();
        router.setId(96L);
        router.setName("BDK-SITE");
        router.setIpAddress("10.8.1.20");
        router.setPort(8728);
        router.setUsername("api");
        router.setPassword("cipher");
        HotspotSession session = new HotspotSession();
        session.setId(30824L);
        session.setVoucherCode("1F3868EA");
        session.setMacAddress(MAC);
        session.setCompanyId("CMP-BST-002");
        session.setPackageName("Daily");
        session.setSessionStatus(status);
        session.setExpiresAt(expiresAt);
        session.setDevice(router);
        return session;
    }

    private void accounting(HotspotSession session, String type) throws Exception {
        when(sessions.findSessionsByAccountingIdentifier(any(), any())).thenReturn(List.of(session));
        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername(session.getVoucherCode());
        request.setCallingStationId(MAC);
        request.setAcctStatusType(type);
        service().handleRadiusAccounting(request);
    }

    @Test
    void aStopLeavesAPaidSessionRunning() throws Exception {
        HotspotSession session = session("ACTIVE", BusinessTime.nowEat().plusHours(9));

        accounting(session, "Stop");

        assertThat(session.getSessionStatus()).isEqualTo("ACTIVE");
        assertThat(session.getEndedAt()).isNull();
    }

    @Test
    void aStopAfterTheEndLeavesTheSessionToTheExpiryJob() throws Exception {
        // the expiry job marks it EXPIRED and removes its RADIUS login
        HotspotSession session = session("ACTIVE", BusinessTime.nowEat().minusMinutes(1));

        accounting(session, "Stop");

        assertThat(session.getSessionStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void aSessionCutByAStopBeforeTheFixComesBackWhenTheDeviceSignsIn() throws Exception {
        HotspotSession session = session("DISCONNECTED", BusinessTime.nowEat().plusHours(9));
        session.setEndedAt(BusinessTime.nowEat().minusHours(3));
        when(radius.hasUncappedLogin("1F3868EA")).thenReturn(true);

        accounting(session, "Start");

        assertThat(session.getSessionStatus()).isEqualTo("ACTIVE");
        assertThat(session.getEndedAt()).isNull();
    }

    @Test
    void aSessionStaffDisconnectedStaysDisconnected() throws Exception {
        // staff disconnect removed the RADIUS login; the router had not dropped the device yet
        HotspotSession session = session("DISCONNECTED", BusinessTime.nowEat().plusHours(9));
        when(radius.hasUncappedLogin("1F3868EA")).thenReturn(false);

        accounting(session, "Interim-Update");

        assertThat(session.getSessionStatus()).isEqualTo("DISCONNECTED");
    }

    @Test
    void aPausedSessionStaysPaused() throws Exception {
        HotspotSession session = session("PAUSED", BusinessTime.nowEat().plusDays(4));

        accounting(session, "Interim-Update");

        assertThat(session.getSessionStatus()).isEqualTo("PAUSED");
    }

    @Test
    void theReconnectCheckSignsBackTheDeviceTheRouterSees() throws Exception {
        HotspotSession session = session("ACTIVE", BusinessTime.nowEat().plusHours(2));
        when(sessions.findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(
                eq(MAC), eq("ACTIVE"), any())).thenReturn(Optional.of(session));
        when(credentials.decryptWithFallback(anyString(), any())).thenReturn("secret");
        when(mikrotikClient.executeCommand(eq("/ip/hotspot/host/print"), any(String[].class)))
                .thenReturn(List.of(Map.of("mac-address", MAC)));

        ReconnectResponse response = service().checkReconnect(MAC, "10.5.50.23");

        assertThat(response.isHasActiveSession()).isTrue();
        assertThat(response.getMinutesRemaining()).isBetween(118L, 120L);
        assertThat(response.getPackageName()).isEqualTo("Daily");
        assertThat(session.getIpAddress()).isEqualTo("10.5.50.23");
        verify(radius).createHotspotUsersBatch(any());
    }

    @Test
    void theReconnectCheckRefusesAMacTheRouterDoesNotSeeAtThatAddress() throws Exception {
        HotspotSession session = session("ACTIVE", BusinessTime.nowEat().plusHours(2));
        when(sessions.findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(
                eq(MAC), eq("ACTIVE"), any())).thenReturn(Optional.of(session));
        when(credentials.decryptWithFallback(anyString(), any())).thenReturn("secret");
        when(mikrotikClient.executeCommand(eq("/ip/hotspot/host/print"), any(String[].class)))
                .thenReturn(List.of(Map.of("mac-address", "AA:BB:CC:DD:EE:FF")));

        ReconnectResponse response = service().checkReconnect(MAC, "10.5.50.23");

        assertThat(response.isHasActiveSession()).isFalse();
        verify(radius, never()).createHotspotUsersBatch(any());
    }
}
