package com.ikonex.ibs_api.networkdevice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.client.RouterConnectGuard;
import com.ikonex.ibs_api.networkdevice.dto.DeviceCacheData;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** The only writer of persisted device-health state. */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceHealthService {
    private final NetworkDeviceRepository deviceRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;
    private final ObjectMapper objectMapper;
    private final TenantRunner tenantRunner;

    @Value("${network-device.health.connect-timeout-ms:3000}")
    private int connectTimeoutMs;

    public void refreshAllActiveMikrotikDevices() {
        List<NetworkDevice> mikrotiks = deviceRepository.findByActiveTrue().stream()
                .filter(device -> "MIKROTIK".equalsIgnoreCase(device.getDeviceType()))
                .toList();
        tenantRunner.forEachByCompany("job:device-health", mikrotiks, NetworkDevice::getCompanyId, this::refresh);
    }

    public boolean refresh(NetworkDevice device) {
        LocalDateTime checkedAt = LocalDateTime.now();
        int port = device.getPort() == null ? 8728 : device.getPort();
        String host = firstReachableHost(device, port);
        DeviceCacheData cache = new DeviceCacheData();
        boolean wasOnline = Boolean.TRUE.equals(device.getOnline());

        device.setLastCheckedAt(checkedAt);
        device.setOnline(host != null);
        device.setApiAuthenticated(false);

        if (host == null) {
            applyFailure(device, cache, "RouterOS API port is unreachable");
            writeHealth(device);
            return false;
        }

        try {
            String password = aesEncryptionUtil.decrypt(device.getPassword());
            mikrotikClient.connect(host, port, device.getUsername(), password);
            populateCache(device, cache);
            device.setOnline(true);
            device.setApiAuthenticated(true);
            device.setHealthDetail(null);
            device.setLastSeenAt(checkedAt);
            cache.setOnline(true);
            cache.setApiAuthenticated(true);
            if (!wasOnline) {
                log.info("[HealthCheck] Device '{}' is reachable and RouterOS API authenticated via {}", device.getName(), host);
            }
            device.setJsonrecord(objectMapper.writeValueAsString(cache));
            writeHealth(device);
            return true;
        } catch (Exception e) {
            // A successful TCP probe still means ONLINE; this separately identifies API/auth failure.
            applyFailure(device, cache, "RouterOS API authentication or status query failed");
            device.setOnline(true);
            writeHealth(device);
            log.warn("[HealthCheck] Device '{}' reachable via {} but RouterOS API is unavailable", device.getName(), host);
            return false;
        } finally {
            mikrotikClient.disconnect();
        }
    }

    /** Only the columns this check owns: the rest of the record may have changed during the round. */
    private void writeHealth(NetworkDevice device) {
        deviceRepository.writeHealth(device.getId(), device.getLastCheckedAt(), device.getOnline(),
                device.getApiAuthenticated(), device.getHealthDetail(), device.getLastSeenAt(),
                device.getJsonrecord(), device.getCpuLoad(), device.getUptime());
    }

    private String firstReachableHost(NetworkDevice device, int port) {
        Set<String> candidates = new LinkedHashSet<>();
        if (device.getVpnIp() != null && !device.getVpnIp().isBlank()) candidates.add(device.getVpnIp());
        if (device.getIpAddress() != null && !device.getIpAddress().isBlank()) candidates.add(device.getIpAddress());
        for (String host : candidates) {
            if (isDeviceOnline(host, port)) return host;
        }
        return null;
    }

    /** Always probes, never held off: this 30 s check is how a router that came back is noticed. */
    public boolean isDeviceOnline(String ipAddress, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(ipAddress, port), connectTimeoutMs);
            RouterConnectGuard.shared().record(ipAddress, port, null);
            return true;
        } catch (IOException e) {
            RouterConnectGuard.shared().record(ipAddress, port, e);
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void populateCache(NetworkDevice device, DeviceCacheData cache) {
        List<Map<String, String>> identity = mikrotikClient.executeCommand("/system/identity/print");
        if (!identity.isEmpty()) cache.setIdentity(identity.get(0).getOrDefault("name", device.getName()));
        List<Map<String, String>> resource = mikrotikClient.executeCommand("/system/resource/print");
        if (!resource.isEmpty()) {
            Map<String, String> values = resource.get(0);
            cache.setUptime(values.getOrDefault("uptime", ""));
            cache.setVersion(values.getOrDefault("version", ""));
            cache.setCpuLoad(values.getOrDefault("cpu-load", "") + "%");
            cache.setFreeMemory(values.getOrDefault("free-memory", ""));
            cache.setTotalMemory(values.getOrDefault("total-memory", ""));
            device.setCpuLoad(cache.getCpuLoad());
            device.setUptime(cache.getUptime());
        }
        cache.setInterfaces(recordsOnly(mikrotikClient.executeCommand("/interface/print")));
        cache.setNeighbors(recordsOnly(mikrotikClient.executeCommand("/ip/neighbor/print")));
    }

    private List<Map<String, String>> recordsOnly(List<Map<String, String>> records) {
        return records.stream().filter(com.ikonex.ibs_api.networkdevice.client.RouterOsReplies::isRecord).collect(Collectors.toList());
    }

    private void applyFailure(NetworkDevice device, DeviceCacheData cache, String detail) {
        device.setApiAuthenticated(false);
        device.setHealthDetail(detail);
        cache.setOnline(Boolean.TRUE.equals(device.getOnline()));
        cache.setApiAuthenticated(false);
        cache.setHealthDetail(detail);
        try {
            device.setJsonrecord(objectMapper.writeValueAsString(cache));
        } catch (Exception ignored) {
            log.warn("[HealthCheck] Could not serialize health cache for device {}", device.getId());
        }
    }
}
