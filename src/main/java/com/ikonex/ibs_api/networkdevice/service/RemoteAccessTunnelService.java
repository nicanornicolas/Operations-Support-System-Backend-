package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.platform.tenancy.TenantTaskDecorator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Track 1 — Network Edge Remote Access.
 *
 * Phase 1A: on-demand WinBox reverse relays. Each relay binds one public port
 * from a pooled range ({@code 0.0.0.0:<port>} → {@code <vpnIp>:8291}) with
 * JIT caller-IP locking: the requester's public IP captured at allocation is
 * compared against every accepted client socket's source IP and mismatches
 * are dropped immediately. Lease expiry closes the listener only; established
 * sockets survive until the 60-minute idle threshold or explicit deallocate.
 *
 * Phase 1B: a single-loopback WebFig multiplexer on {@code 127.0.0.1:46800}.
 * Nginx routes {@code webfig-<deviceId>.<suffix>} at root to that socket,
 * passing {@code X-Device-Id}; the multiplexer resolves the device and
 * streams bidirectionally to {@code <vpnIp>:80}. Per-device gating comes from
 * the DB ({@code webfigProxyEnabled} + non-expired lease), not a socket.
 *
 * No virtual threads (Java 17) — all concurrency is a pooled ExecutorService.
 */
@Service
public class RemoteAccessTunnelService {

    private static final Logger log = LoggerFactory.getLogger(RemoteAccessTunnelService.class);
    private static final int MAX_HTTP_HEAD_BYTES = 32 * 1024;
    private static final Pattern DEVICE_ID_HEADER = Pattern.compile("(?im)^X-Device-Id:\\s*(\\d+)\\s*$");
    private static final Pattern WEBFIG_HOST = Pattern.compile("(?im)^Host:\\s*(?:webfig|wfig)-([0-9]+)\\.");
    private static final Pattern REAL_IP_HEADER = Pattern.compile("(?im)^X-Real-IP:\\s*(\\S+)\\s*$");

    private static final String SWEEP_ACTOR = "job:tunnel-lease-sweep";

    private final NetworkDeviceRepository deviceRepository;
    private final TunnelSettings settings;
    private final TenantRunner tenantRunner;
    private final ExecutorService relayExecutor = Executors.newCachedThreadPool();

    /**
     * Relay threads forward raw TCP to routers of any company and outlive the request
     * that opened the tunnel: they run with platform scope, never the opener's company.
     */
    private Future<?> submitRelay(Runnable task) {
        return relayExecutor.submit(TenantTaskDecorator.asPlatform("system:tunnel-relay", task));
    }

    /** Live WinBox relays keyed by the bound public port. */
    private final Map<Integer, WinBoxRelay> activeWinboxRelays = new ConcurrentHashMap<>();
    /** deviceId → relay port so deallocate/cleanup can find a relay by device. */
    private final Map<Long, Integer> deviceToPort = new ConcurrentHashMap<>();
    /**
     * Ports the database records against a device (port → device id), as last seen by the
     * sweep. winbox_tunnel_port is unique across all companies, and a request can only see
     * its own company's devices, so the sweep (platform scope) is what knows the ports of
     * the others. A port recorded for another device is never handed out: saving it would
     * break the unique rule (the 2026-10-11 DATA_CONFLICT on "Enable WinBox").
     */
    private final Map<Integer, Long> portsInDatabase = new ConcurrentHashMap<>();

    private volatile ServerSocket webfigMultiplexer;

    public RemoteAccessTunnelService(NetworkDeviceRepository deviceRepository, TunnelSettings settings,
                                     TenantRunner tenantRunner) {
        this.deviceRepository = deviceRepository;
        this.settings = settings;
        this.tenantRunner = tenantRunner;
    }

    @PostConstruct
    void start() {
        if (!settings.isEnabled()) {
            log.warn("Remote-access tunnels disabled (tunnel.enabled=false) — WebFig multiplexer not started");
            return;
        }
        startWebfigMultiplexer();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // WinBox relays
    // ─────────────────────────────────────────────────────────────────────────

    @Transactional
    public Map<String, Object> allocate(Long deviceId, String authorizedClientIp) {
        ensureEnabled();
        NetworkDevice device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        if (!settings.isCompanyAllowed(device.getCompanyId())) {
            throw new IllegalArgumentException("Device company is not allowed for remote access");
        }
        String vpnIp = normalizedVpnIp(device.getVpnIp());
        if (vpnIp == null || vpnIp.isBlank()) {
            throw new IllegalArgumentException("Device has no VPN IP for tunnel access");
        }

        boolean hadRelay = deviceToPort.containsKey(deviceId);
        int port = allocateOrReusePort(deviceId, vpnIp, authorizedClientIp);

        LocalDateTime now = BusinessTime.nowEat();
        device.setWinboxTunnelPort(port);
        device.setWebfigProxyEnabled(settings.isWebfigEnabled());
        device.setTunnelAuthorizedIp(authorizedClientIp);
        device.setTunnelAllocatedAt(now);
        device.setTunnelExpiresAt(now.plusHours(settings.getLeaseHours()));
        try {
            // flushed here, not at commit: a refused port must be handled while the relay can still be closed
            deviceRepository.saveAndFlush(device);
        } catch (DataIntegrityViolationException e) {
            // Another device still has this port on record (a lease from before a restart that
            // the sweep has not cleared yet). Left open, the relay would make every retry pick
            // the same port again; closed and remembered, the next try gets a different one.
            log.warn("WinBox port {} refused for device {}: recorded against another device", port, deviceId);
            portsInDatabase.putIfAbsent(port, -1L);
            closeWinBoxRelay(deviceId, port);
            throw new ApiException("WinBox port " + port + " is still recorded against another router from an"
                    + " earlier session. Click Enable WinBox again to get a different port.", HttpStatus.CONFLICT);
        } catch (RuntimeException e) {
            if (!hadRelay) {
                closeWinBoxRelay(deviceId, port);
            }
            throw e;
        }
        portsInDatabase.put(port, deviceId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deviceId", deviceId);
        result.put("routerName", device.getName());
        result.put("winboxEndpoint", settings.getPublicIp() + ":" + port);
        result.put("port", port);
        result.put("webConsoleUrl", settings.isWebfigEnabled()
                ? "https://webfig-" + deviceId + "." + settings.getWebfigHostSuffix() + "/"
                : null);
        result.put("tunnelExpiresAt", device.getTunnelExpiresAt());
        return result;
    }

    @Transactional
    public Map<String, Object> deallocate(Long deviceId) {
        NetworkDevice device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        closeWinBoxRelay(deviceId, device.getWinboxTunnelPort());
        if (device.getWinboxTunnelPort() != null) {
            portsInDatabase.remove(device.getWinboxTunnelPort(), deviceId);
        }
        device.setWinboxTunnelPort(null);
        device.setWebfigProxyEnabled(false);
        device.setTunnelAuthorizedIp(null);
        device.setTunnelAllocatedAt(null);
        device.setTunnelExpiresAt(null);
        deviceRepository.save(device);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deviceId", deviceId);
        result.put("routerName", device.getName());
        result.put("port", null);
        result.put("webConsoleUrl", null);
        return result;
    }

    private int allocateOrReusePort(Long deviceId, String vpnIp, String authorizedClientIp) {
        synchronized (settings) {
            Integer existingPort = deviceToPort.get(deviceId);
            if (existingPort != null) {
                WinBoxRelay relay = activeWinboxRelays.get(existingPort);
                if (relay != null && !relay.isClosed()) {
                    relay.refreshJitLock(authorizedClientIp);
                    return existingPort;
                }
            }
            return startWinBoxRelay(deviceId, vpnIp, authorizedClientIp);
        }
    }

    private int startWinBoxRelay(Long deviceId, String vpnIp, String authorizedClientIp) {
        for (int port = settings.getWinboxPortRangeStart(); port <= settings.getWinboxPortRangeEnd(); port++) {
            if (activeWinboxRelays.containsKey(port)) continue;
            Long recordedFor = portsInDatabase.get(port);
            if (recordedFor != null && !recordedFor.equals(deviceId)) continue;
            try {
                ServerSocket socket = new ServerSocket();
                socket.setReuseAddress(false);
                socket.bind(new InetSocketAddress("0.0.0.0", port), 16);
                WinBoxRelay relay = new WinBoxRelay(
                        socket, deviceId, vpnIp, settings.getWinboxTargetPort(), authorizedClientIp);
                activeWinboxRelays.put(port, relay);
                deviceToPort.put(deviceId, port);
                submitRelay(() -> serveWinBoxRelay(relay));
                log.info("WinBox relay started for device {} on 0.0.0.0:{} → {}:{}",
                        deviceId, port, vpnIp, settings.getWinboxTargetPort());
                return port;
            } catch (IOException e) {
                log.warn("WinBox relay bind failed on port {} — trying next", port);
            }
        }
        throw new IllegalStateException("No free WinBox tunnel port available in range "
                + settings.getWinboxPortRangeStart() + "-" + settings.getWinboxPortRangeEnd());
    }

    private void serveWinBoxRelay(WinBoxRelay relay) {
        ServerSocket serverSocket = relay.serverSocket;
        while (!serverSocket.isClosed()) {
            Socket client;
            try {
                client = serverSocket.accept();
            } catch (SocketException e) {
                break;
            } catch (IOException e) {
                if (!serverSocket.isClosed()) log.warn("WinBox relay accept error: {}", e.getMessage());
                break;
            }

            String sourceIp = client.getInetAddress() == null ? null : client.getInetAddress().getHostAddress();
            String authorizedIp = relay.getAuthorizedIp();
            if (authorizedIp != null && !authorizedIp.isBlank() && sourceIp != null && !authorizedIp.equals(sourceIp)) {
                log.warn("WinBox relay port {} dropped unauthorized peer {} (authorized {})",
                        serverSocket.getLocalPort(), sourceIp, authorizedIp);
                closeQuietly(client);
                continue;
            }

            Socket target = null;
            try {
                target = new Socket();
                target.connect(new InetSocketAddress(relay.targetHost, relay.targetPort), 5_000);
            } catch (IOException e) {
                log.warn("WinBox relay {} could not reach target {}:{} — {}",
                        serverSocket.getLocalPort(), relay.targetHost, relay.targetPort, e.getMessage());
                closeQuietly(client);
                continue;
            }

            Socket finalTarget = target;
            submitRelay(() -> forwardBidirectional(relay, client, finalTarget));
        }
    }

    /**
     * Two-thread bidirectional forwarder joined via {@code Future.get}. Closing
     * both sockets when the first direction ends unblocks the opposite pump.
     */
    private void forwardBidirectional(WinBoxRelay relay, Socket a, Socket b) {
        relay.activeSockets.add(a);
        relay.activeSockets.add(b);
        relay.touch();
        Future<?> aToB = submitRelay(() -> pump(relay, a, b));
        Future<?> bToA = submitRelay(() -> pump(relay, b, a));
        try {
            aToB.get();
        } catch (Exception ignored) {
        }
        closeQuietly(a);
        closeQuietly(b);
        try {
            bToA.get();
        } catch (Exception ignored) {
        }
        relay.activeSockets.remove(a);
        relay.activeSockets.remove(b);
    }

    private void pump(WinBoxRelay relay, Socket src, Socket dst) {
        try (InputStream in = src.getInputStream(); OutputStream out = dst.getOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (n > 0) {
                    out.write(buffer, 0, n);
                    out.flush();
                    relay.touch();
                }
            }
        } catch (IOException ignored) {
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // WebFig multiplexer (Phase 1B)
    // ─────────────────────────────────────────────────────────────────────────

    private void startWebfigMultiplexer() {
        if (!settings.isWebfigEnabled()) return;
        try {
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress("127.0.0.1", settings.getWebfigLoopbackPort()), 64);
            this.webfigMultiplexer = socket;
            submitRelay(this::serveWebfigMultiplexer);
            log.info("WebFig multiplexer listening on 127.0.0.1:{}", settings.getWebfigLoopbackPort());
        } catch (IOException e) {
            log.error("Failed to bind WebFig multiplexer on 127.0.0.1:{} — {}", settings.getWebfigLoopbackPort(), e.getMessage());
        }
    }

    private void serveWebfigMultiplexer() {
        ServerSocket socket = this.webfigMultiplexer;
        if (socket == null) return;
        while (!socket.isClosed()) {
            Socket client;
            try {
                client = socket.accept();
            } catch (SocketException e) {
                break;
            } catch (IOException e) {
                if (!socket.isClosed()) log.error("WebFig multiplexer accept error: {}", e.getMessage());
                break;
            }
            submitRelay(() -> handleWebfigConnection(client));
        }
    }

    private void handleWebfigConnection(Socket client) {
        Socket target = null;
        try {
            byte[] head = readRequestHead(client.getInputStream());
            String headText = new String(head, StandardCharsets.UTF_8);
            Long deviceId = extractDeviceId(headText);
            if (deviceId == null) {
                writeHttpResponse(client, 403, "Missing or invalid device id");
                return;
            }
            NetworkDevice device = deviceRepository.findById(deviceId).orElse(null);
            if (device == null
                    || !Boolean.TRUE.equals(device.getWebfigProxyEnabled())
                    || device.getTunnelExpiresAt() == null
                    || device.getTunnelExpiresAt().isBefore(BusinessTime.nowEat())) {
                writeHttpResponse(client, 403, "Web console is disabled or lease expired");
                return;
            }
            // Same lock as the WinBox relay: the lease belongs to the address that asked for it.
            // The reverse proxy sets X-Real-IP; without it (direct loopback use) there is nothing to compare.
            Matcher realIp = REAL_IP_HEADER.matcher(headText);
            String authorizedIp = device.getTunnelAuthorizedIp();
            if (authorizedIp != null && !authorizedIp.isBlank() && realIp.find()
                    && !authorizedIp.trim().equals(realIp.group(1))) {
                log.warn("WebFig proxy for device {} refused peer {} (authorized {})",
                        deviceId, realIp.group(1), authorizedIp);
                writeHttpResponse(client, 403, "This web console was opened from another network address. "
                        + "Enable remote access again from the Routers page and retry.");
                return;
            }
            String vpnIp = normalizedVpnIp(device.getVpnIp());
            if (vpnIp == null || vpnIp.isBlank()) {
                writeHttpResponse(client, 403, "Device has no VPN IP");
                return;
            }
            target = new Socket();
            target.connect(new InetSocketAddress(vpnIp, settings.getWebfigTargetPort()), 5_000);
            OutputStream targetOut = target.getOutputStream();
            targetOut.write(head);
            targetOut.flush();
            forwardWebfig(client, target);
        } catch (ConnectException e) {
            log.warn("WebFig proxy target unreachable: {}", e.getMessage());
            writeHttpResponse(client, 502, "Router unreachable");
        } catch (Exception e) {
            log.warn("WebFig proxy error: {}", e.getMessage());
            closeQuietly(client);
            closeQuietly(target);
        }
    }

    private void forwardWebfig(Socket client, Socket target) {
        Future<?> a = submitRelay(() -> pumpRaw(client, target));
        Future<?> b = submitRelay(() -> pumpRaw(target, client));
        try {
            a.get();
        } catch (Exception ignored) {
        }
        closeQuietly(client);
        closeQuietly(target);
        try {
            b.get();
        } catch (Exception ignored) {
        }
    }

    private void pumpRaw(Socket src, Socket dst) {
        try (InputStream in = src.getInputStream(); OutputStream out = dst.getOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (n > 0) {
                    out.write(buffer, 0, n);
                    out.flush();
                }
            }
        } catch (IOException ignored) {
        }
    }

    private byte[] readRequestHead(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int state = 0;
        int b;
        while ((b = in.read()) != -1) {
            buffer.write(b);
            if (buffer.size() > MAX_HTTP_HEAD_BYTES) throw new IOException("Request head too large");
            if (state == 0 && b == '\r') state = 1;
            else if (state == 1 && b == '\n') state = 2;
            else if (state == 2 && b == '\r') state = 3;
            else if (state == 3 && b == '\n') return buffer.toByteArray();
            else state = (b == '\r') ? 1 : 0;
        }
        throw new IOException("Connection closed before request head completed");
    }

    private Long extractDeviceId(String headText) {
        // Host first: the reverse proxy only routes webfig-<id> hosts here, while a
        // browser could add its own X-Device-Id to reach another router's lease.
        Matcher host = WEBFIG_HOST.matcher(headText);
        if (host.find()) return Long.parseLong(host.group(1));
        Matcher header = DEVICE_ID_HEADER.matcher(headText);
        if (header.find()) return Long.parseLong(header.group(1));
        return null;
    }

    private void writeHttpResponse(Socket client, int status, String reason) {
        String statusText = switch (status) {
            case 403 -> "Forbidden";
            case 502 -> "Bad Gateway";
            default -> "Bad Request";
        };
        String body = reason;
        String response = "HTTP/1.1 " + status + " " + statusText + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n" + body;
        try {
            OutputStream out = client.getOutputStream();
            out.write(response.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException ignored) {
        } finally {
            closeQuietly(client);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Cleanup / lifecycle
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Lease sweep (20 seconds after start, then every 5 minutes). The early first run clears
     * the leases a restart left behind before anyone asks for a port.
     *
     * Lease expiry closes the WinBox listener — no new connections accepted —
     * and clears the device columns. Established sockets are terminated only
     * by the idle threshold (60 minutes of no traffic) or an explicit
     * deallocate, so an actively-used session is never hard-dropped mid-work
     * past the 2h mark. The kill-switch ({@code tunnel.enabled=false}) closes
     * every relay and multiplexer.
     */
    @Scheduled(initialDelay = 20_000, fixedDelay = 300_000)
    public void cleanupExpiredLeases() {
        // Read in platform scope (every company's devices). No transaction here: a device row
        // can only be changed under its own company, so each clear opens its own below.
        List<NetworkDevice> devices = deviceRepository.findAll();
        Map<Long, NetworkDevice> byId = new LinkedHashMap<>();
        for (NetworkDevice device : devices) byId.put(device.getId(), device);
        Map<Long, NetworkDevice> toClear = new LinkedHashMap<>();

        if (!settings.isEnabled()) {
            log.warn("Remote-access tunnels disabled — closing all active relays");
            for (Long deviceId : List.copyOf(deviceToPort.keySet())) {
                closeWinBoxRelay(deviceId, activeWinboxRelays.get(deviceToPort.get(deviceId)));
            }
            for (NetworkDevice device : devices) {
                if (device.getWinboxTunnelPort() != null) toClear.put(device.getId(), device);
            }
            closeQuietly(webfigMultiplexer);
            clearLeases(toClear, devices);
            return;
        }

        LocalDateTime now = BusinessTime.nowEat();

        for (NetworkDevice device : devices) {
            Integer port = device.getWinboxTunnelPort();
            boolean leaseExpired = device.getTunnelExpiresAt() != null
                    && device.getTunnelExpiresAt().isBefore(now);
            if (port != null && leaseExpired) {
                WinBoxRelay relay = activeWinboxRelays.get(port);
                if (relay != null) {
                    closeQuietly(relay.serverSocket);
                    log.info("WinBox relay port {} lease expired — listener closed, established sockets pending idle sweep", port);
                }
                toClear.put(device.getId(), device);
                continue;
            }
            if (port != null && !activeWinboxRelays.containsKey(port)) {
                // Relays live in memory: after a restart the stored port has no listener.
                log.info("WinBox relay port {} of device {} has no listener (restart) — clearing the lease", port, device.getId());
                toClear.put(device.getId(), device);
            }
        }

        for (Map.Entry<Integer, WinBoxRelay> entry : List.copyOf(activeWinboxRelays.entrySet())) {
            WinBoxRelay relay = entry.getValue();
            long idleMillis = relay.idleMillis();
            if (idleMillis > settings.getIdleMinutes() * 60_000L) {
                log.info("WinBox relay port {} idle for {}ms — closing", entry.getKey(), idleMillis);
                closeWinBoxRelay(relay.deviceId, relay);
                NetworkDevice device = byId.get(relay.deviceId);
                if (device != null) toClear.put(device.getId(), device);
            }
        }

        clearLeases(toClear, devices);
    }

    /**
     * Clears the lease columns of {@code toClear}, each under its own company (row security
     * refuses the change otherwise: before this, a lease left by a restart was never cleared
     * and its port stayed taken), then records which ports the database still holds.
     */
    private void clearLeases(Map<Long, NetworkDevice> toClear, List<NetworkDevice> devices) {
        Set<Long> cleared = ConcurrentHashMap.newKeySet();
        tenantRunner.forEachByCompany(SWEEP_ACTOR, toClear.values(), NetworkDevice::getCompanyId, seen -> {
            // read again under the company: a lease opened since the sweep read the list is left alone
            NetworkDevice current = deviceRepository.findById(seen.getId()).orElse(null);
            if (current != null && java.util.Objects.equals(current.getTunnelAllocatedAt(), seen.getTunnelAllocatedAt())) {
                clearTunnelColumns(seen.getId());
                cleared.add(seen.getId());
            }
        });
        if (cleared.size() < toClear.size()) {
            log.error("WinBox lease sweep: {} of {} stale lease(s) could not be cleared; their ports stay reserved",
                    toClear.size() - cleared.size(), toClear.size());
        }
        Map<Integer, Long> held = new LinkedHashMap<>();
        for (NetworkDevice device : devices) {
            Integer port = device.getWinboxTunnelPort();
            if (port != null && !cleared.contains(device.getId())) held.put(port, device.getId());
        }
        // relays opened while the sweep was reading are on record too
        deviceToPort.forEach((deviceId, port) -> held.putIfAbsent(port, deviceId));
        portsInDatabase.keySet().retainAll(held.keySet());
        portsInDatabase.putAll(held);
    }

    private void clearTunnelColumns(Long deviceId) {
        deviceRepository.findById(deviceId).ifPresent(device -> {
            device.setWinboxTunnelPort(null);
            device.setWebfigProxyEnabled(false);
            device.setTunnelAuthorizedIp(null);
            device.setTunnelAllocatedAt(null);
            device.setTunnelExpiresAt(null);
            deviceRepository.save(device);
        });
    }

    private void closeWinBoxRelay(Long deviceId, WinBoxRelay relay) {
        if (relay == null) return;
        activeWinboxRelays.remove(relay.serverSocket.getLocalPort());
        deviceToPort.remove(deviceId);
        closeQuietly(relay.serverSocket);
        for (Socket socket : List.copyOf(relay.activeSockets)) closeQuietly(socket);
        relay.activeSockets.clear();
    }

    private void closeWinBoxRelay(Long deviceId, Integer port) {
        if (port == null) return;
        closeWinBoxRelay(deviceId, activeWinboxRelays.get(port));
    }

    @PreDestroy
    public void shutdown() {
        for (Long deviceId : List.copyOf(deviceToPort.keySet())) {
            closeWinBoxRelay(deviceId, activeWinboxRelays.get(deviceToPort.get(deviceId)));
        }
        closeQuietly(webfigMultiplexer);
        relayExecutor.shutdownNow();
    }

    private void ensureEnabled() {
        if (!settings.isEnabled()) {
            throw new IllegalStateException("Remote-access tunnels are disabled (kill-switch)");
        }
    }

    private static String normalizedVpnIp(String vpnIp) {
        if (vpnIp == null) return null;
        String trimmed = vpnIp.trim();
        int slash = trimmed.indexOf('/');
        return slash > 0 ? trimmed.substring(0, slash) : trimmed;
    }

    private static void closeQuietly(ServerSocket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    /**
     * Runtime state of one WinBox relay: the listening socket, its JIT-authorized
     * caller IP (volatile — refreshed on re-allocation), the target, and the
     * established sockets being idle-tracked.
     */
    private static final class WinBoxRelay {
        private final ServerSocket serverSocket;
        private final Long deviceId;
        private final String targetHost;
        private final int targetPort;
        private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
        private final AtomicLong lastActivityNanos = new AtomicLong(System.nanoTime());
        private volatile String authorizedIp;

        WinBoxRelay(ServerSocket serverSocket, Long deviceId, String targetHost, int targetPort, String authorizedIp) {
            this.serverSocket = serverSocket;
            this.deviceId = deviceId;
            this.targetHost = targetHost;
            this.targetPort = targetPort;
            this.authorizedIp = authorizedIp;
        }

        String getAuthorizedIp() { return authorizedIp; }

        void refreshJitLock(String authorizedIp) { this.authorizedIp = authorizedIp; }

        void touch() { lastActivityNanos.set(System.nanoTime()); }

        long idleMillis() { return (System.nanoTime() - lastActivityNanos.get()) / 1_000_000L; }

        boolean isClosed() { return serverSocket.isClosed(); }
    }
}