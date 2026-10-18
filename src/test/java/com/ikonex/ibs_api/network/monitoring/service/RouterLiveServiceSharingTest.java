package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.service.RouterApiLoginResolver;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RouterLiveServiceSharingTest {

    private final RouterScopeGuard guard = mock(RouterScopeGuard.class);
    private final RouterApiLoginResolver logins = mock(RouterApiLoginResolver.class);
    private final MikrotikClientManager clients = mock(MikrotikClientManager.class);
    private final MikrotikConnection connection = mock(MikrotikConnection.class);
    private RouterLiveService service;

    private static Map<String, String> row(String... pairs) {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        m.put(".reply", "!re");
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    @BeforeEach
    void setUp() throws Exception {
        NetworkRouter router = new NetworkRouter();
        router.setIdxno(7L);
        router.setName("test-router");
        when(guard.require(7L)).thenReturn(router);
        when(logins.resolve(any())).thenReturn(Optional.of(new RouterApiLoginResolver.ApiLogin("10.0.0.7", 8728, "api", "pw")));
        when(clients.openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString())).thenReturn(connection);
        when(connection.executeCommand("/interface/print")).thenReturn(List.of(row("name", "ether1", "running", "false")));
        service = new RouterLiveService(guard, logins, clients, mock(PppoeAccountRepository.class), mock(CustomerUserRepository.class));
    }

    @Test
    void askingAgainWithinTheShareTimeDoesNotLogInAgain() throws Exception {
        assertEquals("ether1", service.interfaces(7L).get(0).get("name"));
        assertEquals("ether1", service.interfaces(7L).get(0).get("name"));
        verify(clients, times(1)).openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString());
        verify(guard, times(2)).require(7L);   // every caller is still checked
    }

    @Test
    void afterTheShareTimeTheRouterIsAskedAgain() throws Exception {
        ReflectionTestUtils.setField(service, "shareMillis", 0L);
        ReflectionTestUtils.setField(service, "serveMillis", 0L);   // no stored reading (MT-20) either
        service.interfaces(7L);
        Thread.sleep(5);
        service.interfaces(7L);
        verify(clients, times(2)).openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString());
    }

    @Test
    void requestsArrivingDuringAReadWaitForItInsteadOfLoggingIn() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(connection.executeCommand("/interface/print")).thenAnswer(call -> {
            inside.countDown();
            release.await(5, TimeUnit.SECONDS);
            return List.of(row("name", "ether1"));
        });
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<?> first = pool.submit(() -> service.interfaces(7L));
            assertEquals(true, inside.await(5, TimeUnit.SECONDS));
            Future<?> second = pool.submit(() -> service.interfaces(7L));
            Future<?> third = pool.submit(() -> service.interfaces(7L));
            Thread.sleep(200);
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
            third.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        verify(clients, times(1)).openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString());
    }

    @Test
    void aFailedReadIsNotKeptTheNextRequestTriesAgain() throws Exception {
        when(connection.executeCommand("/interface/print"))
                .thenThrow(new IOException("timed out"))
                .thenReturn(List.of(row("name", "ether1")));
        ApiException failed = assertThrows(ApiException.class, () -> service.interfaces(7L));
        assertEquals(502, failed.getStatus().value());
        assertEquals("ether1", service.interfaces(7L).get(0).get("name"));
        verify(clients, times(2)).openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString());
    }

    @Test
    void aRouterTheCallerMayNotSeeIsRefusedBeforeAnyRouterCall() throws Exception {
        when(guard.require(9L)).thenThrow(new ApiException("Router not found", org.springframework.http.HttpStatus.NOT_FOUND));
        assertThrows(ApiException.class, () -> service.interfaces(9L));
        verify(clients, times(0)).openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString());
    }
}
