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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** MT-20: routers someone has open are read in the background; requests get the stored reading. */
class RouterLiveServiceStoredReadingTest {

    private final RouterScopeGuard guard = mock(RouterScopeGuard.class);
    private final RouterApiLoginResolver logins = mock(RouterApiLoginResolver.class);
    private final MikrotikClientManager clients = mock(MikrotikClientManager.class);
    private final MikrotikConnection connection = mock(MikrotikConnection.class);
    private RouterLiveService service;

    private static Map<String, String> row(String... pairs) {
        Map<String, String> m = new HashMap<>();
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
        ReflectionTestUtils.setField(service, "shareMillis", 0L);
    }

    @Test
    void aWatchedRouterIsReadInTheBackgroundAndTheRequestGetsThatReading() throws Exception {
        service.interfaces(7L);                                  // the drawer opens: one read
        when(connection.executeCommand("/interface/print")).thenReturn(List.of(row("name", "ether2", "running", "true")));
        service.refreshWatched();                                // the background reads again
        assertEquals("ether2", service.interfaces(7L).get(0).get("name"));
        // two logins for the interfaces (drawer, background) and one for sessions; none for the second request
        verify(clients, times(3)).openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString());
    }

    @Test
    void aRouterNobodyWatchesAnyMoreIsNotRead() throws Exception {
        service.interfaces(7L);
        ReflectionTestUtils.setField(service, "watchMillis", -1L);   // the watch window has passed
        service.refreshWatched();
        verify(clients, times(1)).openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString());
    }

    @Test
    void anOldReadingIsNeverServed_theRouterIsAskedAndItsSilenceShows() throws Exception {
        service.interfaces(7L);
        ReflectionTestUtils.setField(service, "serveMillis", 0L);   // the stored reading is too old
        when(clients.openConnectionPlaintext(anyString(), anyInt(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("connect timed out"));
        assertThrows(ApiException.class, () -> service.interfaces(7L));
    }
}
