package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.platform.tenancy.TestTenantRunners;
import org.springframework.dao.DataIntegrityViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Focused Track 1 tests on test-only port ranges:
 * byte-forwarding round-trip to a local echo server, unauthorized-IP drop,
 * lease expiry (listener closed + columns cleared while an established socket
 * survives), the idle threshold closing that socket, and the WebFig
 * multiplexer returning 403 for unknown/disabled device ids.
 */
class RemoteAccessTunnelServiceTest {

    private NetworkDeviceRepository repository;
    private RemoteAccessTunnelService service;
    private TunnelSettings settings;

    private static final UUID BDK = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADR = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private final TenantRunner runner = TestTenantRunners.of(
            TestTenantRunners.company(BDK, "BDK"), TestTenantRunners.company(ADR, "ADR"));

    private ServerSocket echoServer;
    private int winboxTargetPort;
    private int webfigLoopbackPort;

    @BeforeEach
    void setUp() throws IOException {
        repository = mock(NetworkDeviceRepository.class);
        when(repository.save(any(NetworkDevice.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.saveAndFlush(any(NetworkDevice.class))).thenAnswer(inv -> inv.getArgument(0));

        echoServer = startEchoServer();
        winboxTargetPort = echoServer.getLocalPort();
        webfigLoopbackPort = freePort();

        settings = new TunnelSettings(
                "203.0.113.10",
                "beesmartbedak.com",
                51400,
                51410,
                winboxTargetPort,
                webfigLoopbackPort,
                80,
                2,
                120,
                true,
                true,
                "");
        service = new RemoteAccessTunnelService(repository, settings, runner);
        service.start();
    }

    @AfterEach
    void tearDown() throws IOException {
        service.shutdown();
        echoServer.close();
    }

    @Test
    void winboxRelayForwardsBytesToEchoTarget() throws Exception {
        when(repository.findById(1L)).thenReturn(Optional.of(device(1L, "127.0.0.1", null, null)));

        Map<String, Object> result = service.allocate(1L, "127.0.0.1");
        int relayPort = (Integer) result.get("port");
        assertTrue(relayPort >= 51400 && relayPort <= 51410);
        assertEquals("203.0.113.10:" + relayPort, result.get("winboxEndpoint"));

        Socket client = new Socket();
        client.connect(new InetSocketAddress("127.0.0.1", relayPort), 5_000);
        client.setSoTimeout(5_000);
        try {
            client.getOutputStream().write("PING-IBS".getBytes(StandardCharsets.UTF_8));
            client.getOutputStream().flush();
            byte[] buf = new byte["PING-IBS".length()];
            readFully(client.getInputStream(), buf);
            assertEquals("PING-IBS", new String(buf, StandardCharsets.UTF_8));
        } finally {
            client.close();
        }
    }

    @Test
    void winboxRelayDropsUnauthorizedSourceIp() throws Exception {
        when(repository.findById(1L)).thenReturn(Optional.of(device(1L, "127.0.0.1", null, null)));

        Map<String, Object> result = service.allocate(1L, "203.0.113.99");
        int relayPort = (Integer) result.get("port");

        // The test client's source IP (127.0.0.1) does not match the JIT lock.
        Socket client = new Socket();
        client.connect(new InetSocketAddress("127.0.0.1", relayPort), 5_000);
        client.setSoTimeout(5_000);
        try {
            client.getOutputStream().write("SHOULD-NOT-ECHO".getBytes(StandardCharsets.UTF_8));
            client.getOutputStream().flush();
            assertEquals(-1, client.getInputStream().read(), "unauthorized peer must be dropped immediately");
        } finally {
            client.close();
        }
    }

    @Test
    void leaseExpiryClosesListenerClearsColumnsButEstablishedSocketSurvives() throws Exception {
        NetworkDevice device = device(1L, "127.0.0.1", null, null);
        when(repository.findById(1L)).thenReturn(Optional.of(device));

        Map<String, Object> result = service.allocate(1L, "127.0.0.1");
        int relayPort = (Integer) result.get("port");

        Socket client = new Socket();
        client.connect(new InetSocketAddress("127.0.0.1", relayPort), 5_000);
        client.setSoTimeout(5_000);
        client.getOutputStream().write("PING".getBytes(StandardCharsets.UTF_8));
        client.getOutputStream().flush();
        byte[] first = new byte[4];
        readFully(client.getInputStream(), first);
        assertEquals("PING", new String(first, StandardCharsets.UTF_8));

        // Expire the lease, then sweep.
        device.setTunnelExpiresAt(BusinessTime.nowEat().minusMinutes(5));
        when(repository.findAll()).thenReturn(List.of(device));
        service.cleanupExpiredLeases();

        // Listener is closed — no new connections accepted.
        assertThrows(IOException.class, () -> new Socket("127.0.0.1", relayPort));

        // The established socket still echoes past the lease mark.
        client.getOutputStream().write("PONG".getBytes(StandardCharsets.UTF_8));
        client.getOutputStream().flush();
        byte[] second = new byte[4];
        readFully(client.getInputStream(), second);
        assertEquals("PONG", new String(second, StandardCharsets.UTF_8));
        client.close();

        // Columns cleared.
        ArgumentCaptor<NetworkDevice> captor = ArgumentCaptor.forClass(NetworkDevice.class);
        verify(repository, times(1)).save(captor.capture());
        NetworkDevice saved = captor.getAllValues().get(captor.getAllValues().size() - 1);
        assertNull(saved.getWinboxTunnelPort());
        assertNull(saved.getTunnelExpiresAt());
    }

    @Test
    void idleThresholdClosesEstablishedSockets() throws Exception {
        when(repository.findById(2L)).thenReturn(Optional.of(device(2L, "127.0.0.1", null, null)));
        when(repository.findAll()).thenReturn(List.of(device(2L, "127.0.0.1", 51401, null)));

        TunnelSettings idleSettings = new TunnelSettings(
                "203.0.113.10", "beesmartbedak.com", 51500, 51510,
                winboxTargetPort, freePort(), 80,
                2, 0, // idle-minutes = 0 → any idle socket is expired
                true, true, "");
        RemoteAccessTunnelService idleService = new RemoteAccessTunnelService(repository, idleSettings, runner);
        idleService.start();
        try {
            Map<String, Object> result = idleService.allocate(2L, "127.0.0.1");
            int relayPort = (Integer) result.get("port");

            Socket client = new Socket();
            client.connect(new InetSocketAddress("127.0.0.1", relayPort), 5_000);
            client.setSoTimeout(5_000);
            client.getOutputStream().write("HI".getBytes(StandardCharsets.UTF_8));
            client.getOutputStream().flush();
            byte[] echoed = new byte[2];
            readFully(client.getInputStream(), echoed);
            assertEquals("HI", new String(echoed, StandardCharsets.UTF_8));

            Thread.sleep(50);

            idleService.cleanupExpiredLeases();

            assertEquals(-1, client.getInputStream().read(), "idle socket must be closed by the sweep");
            client.close();
        } finally {
            idleService.shutdown();
        }
    }

    @Test
    void webfigMultiplexerReturns403ForDisabledAndUnknownDevices() throws Exception {
        NetworkDevice disabled = device(5L, "127.0.0.1", null, null);
        disabled.setWebfigProxyEnabled(false);
        when(repository.findById(5L)).thenReturn(Optional.of(disabled));
        when(repository.findById(99L)).thenReturn(Optional.empty());

        String disabledResponse = httpGet(webfigLoopbackPort, 5L);
        assertTrue(disabledResponse.contains("403"), "disabled device must be gated: " + disabledResponse);

        String unknownResponse = httpGet(webfigLoopbackPort, 99L);
        assertTrue(unknownResponse.contains("403"), "unknown device must be gated: " + unknownResponse);
    }

    @Test
    void webfigMultiplexerLocksLeaseToTheAuthorizedAddress() throws Exception {
        NetworkDevice leased = device(6L, "127.0.0.1", null, BusinessTime.nowEat().plusHours(1));
        leased.setWebfigProxyEnabled(true);
        leased.setTunnelAuthorizedIp("41.90.1.1");
        when(repository.findById(6L)).thenReturn(Optional.of(leased));

        String other = httpGet(webfigLoopbackPort, "webfig-6", "X-Real-IP: 41.90.2.2\r\n");
        assertTrue(other.contains("403"), "another address must be refused: " + other);

        String owner = httpGet(webfigLoopbackPort, "webfig-6", "X-Real-IP: 41.90.1.1\r\n");
        assertTrue(!owner.contains("403"), "the authorized address must get past the lock: " + owner);
    }

    @Test
    void webfigMultiplexerTakesTheDeviceFromTheHostNotAClientHeader() throws Exception {
        NetworkDevice disabled = device(5L, "127.0.0.1", null, null);
        disabled.setWebfigProxyEnabled(false);
        when(repository.findById(5L)).thenReturn(Optional.of(disabled));

        // the host names the gated device 5; a forged header must not switch it to device 7
        String response = httpGet(webfigLoopbackPort, "webfig-5", "X-Device-Id: 7\r\n");
        assertTrue(response.contains("403"), response);
        verify(repository, times(0)).findById(7L);
    }

    // ── The 2026-10-11 DATA_CONFLICT: a port left on record by a restart ──

    @Test
    void sweepClearsALeaseLeftByARestartUnderItsOwnCompany() {
        // another company's router still has the first port on record; nothing listens on it
        NetworkDevice stale = device(54L, "127.0.0.1", 51400, BusinessTime.nowEat().minusHours(3));
        stale.setCompanyId("ADR");
        when(repository.findAll()).thenReturn(List.of(stale));
        when(repository.findById(54L)).thenReturn(Optional.of(stale));
        AtomicReference<UUID> savedUnder = new AtomicReference<>();
        when(repository.save(any(NetworkDevice.class))).thenAnswer(inv -> {
            savedUnder.set(TenantContext.current().map(TenantContext.Binding::tenantId).orElse(null));
            return inv.getArgument(0);
        });

        service.cleanupExpiredLeases();

        assertNull(stale.getWinboxTunnelPort());
        assertEquals(ADR, savedUnder.get(), "row security only lets the owning company change the row");

        // the freed port can be handed out again
        when(repository.findById(1L)).thenReturn(Optional.of(device(1L, "127.0.0.1", null, null)));
        assertEquals(51400, service.allocate(1L, "127.0.0.1").get("port"));
    }

    @Test
    void aPortOnRecordForAnotherRouterIsNotHandedOut() {
        // a lease of a company the sweep cannot clear (unknown company) keeps its port reserved
        NetworkDevice other = device(54L, "127.0.0.1", 51400, BusinessTime.nowEat().minusHours(3));
        other.setCompanyId("GONE");
        when(repository.findAll()).thenReturn(List.of(other));
        when(repository.findById(54L)).thenReturn(Optional.of(other));
        service.cleanupExpiredLeases();

        when(repository.findById(1L)).thenReturn(Optional.of(device(1L, "127.0.0.1", null, null)));
        assertEquals(51401, service.allocate(1L, "127.0.0.1").get("port"));
    }

    @Test
    void aRefusedPortIsReleasedSoTheNextTryGetsAnother() {
        when(repository.findById(1L)).thenReturn(Optional.of(device(1L, "127.0.0.1", null, null)));
        when(repository.saveAndFlush(any(NetworkDevice.class)))
                .thenThrow(new DataIntegrityViolationException("network_device_winbox_tunnel_port_key"))
                .thenAnswer(inv -> inv.getArgument(0));

        ApiException refused = assertThrows(ApiException.class, () -> service.allocate(1L, "127.0.0.1"));
        assertTrue(refused.getMessage().contains("51400"), refused.getMessage());
        // the relay of the failed attempt is gone: nothing listens on the refused port
        assertThrows(IOException.class, () -> new Socket("127.0.0.1", 51400));

        int second = (Integer) service.allocate(1L, "127.0.0.1").get("port");
        assertNotEquals(51400, second);
    }

    // ─────────────────────────────────────────────────────────────────────────

    private String httpGet(int loopbackPort, long deviceId) throws IOException {
        return httpGet(loopbackPort, "webfig-" + deviceId, "X-Device-Id: " + deviceId + "\r\n");
    }

    private String httpGet(int loopbackPort, String hostLabel, String extraHeaders) throws IOException {
        Socket client = new Socket();
        client.connect(new InetSocketAddress("127.0.0.1", loopbackPort), 5_000);
        client.setSoTimeout(5_000);
        try {
            String request = "GET / HTTP/1.1\r\n"
                    + "Host: " + hostLabel + ".beesmartbedak.com\r\n"
                    + extraHeaders
                    + "Connection: close\r\n\r\n";
            client.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            client.getOutputStream().flush();
            return new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } finally {
            client.close();
        }
    }

    private NetworkDevice device(Long id, String vpnIp, Integer winboxPort, LocalDateTime expiresAt) {
        NetworkDevice device = new NetworkDevice();
        device.setId(id);
        device.setName("RTR-TEST-" + id);
        device.setVpnIp(vpnIp);
        device.setCompanyId("BDK");
        device.setWinboxTunnelPort(winboxPort);
        device.setTunnelExpiresAt(expiresAt);
        return device;
    }

    private ServerSocket startEchoServer() throws IOException {
        ServerSocket server = new ServerSocket();
        server.bind(new InetSocketAddress("127.0.0.1", 0));
        Thread listener = new Thread(() -> {
            try {
                while (!server.isClosed()) {
                    Socket client = server.accept();
                    Thread handler = new Thread(() -> {
                        try (InputStream in = client.getInputStream();
                             OutputStream out = client.getOutputStream()) {
                            byte[] buf = new byte[256];
                            int n;
                            while ((n = in.read(buf)) != -1) {
                                out.write(buf, 0, n);
                                out.flush();
                            }
                        } catch (IOException ignored) {
                        } finally {
                            try {
                                client.close();
                            } catch (IOException ignored) {
                            }
                        }
                    });
                    handler.setDaemon(true);
                    handler.start();
                }
            } catch (IOException ignored) {
            }
        });
        listener.setDaemon(true);
        listener.start();
        return server;
    }

    private int freePort() throws IOException {
        ServerSocket socket = new ServerSocket(0);
        int port = socket.getLocalPort();
        socket.close();
        return port;
    }

    private void readFully(InputStream in, byte[] buffer) throws IOException {
        int offset = 0;
        while (offset < buffer.length) {
            int n = in.read(buffer, offset, buffer.length - offset);
            if (n < 0) throw new IOException("EOF before full payload");
            offset += n;
        }
    }
}