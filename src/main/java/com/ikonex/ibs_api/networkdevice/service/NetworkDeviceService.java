package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.AddDeviceRequest;
import com.ikonex.ibs_api.networkdevice.dto.DeviceResponse;
import com.ikonex.ibs_api.networkdevice.dto.DeviceStatusResponse;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class NetworkDeviceService {

    private final NetworkDeviceRepository deviceRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;

    public NetworkDeviceService(NetworkDeviceRepository deviceRepository,
                                AesEncryptionUtil aesEncryptionUtil,
                                MikrotikClient mikrotikClient) {
        this.deviceRepository  = deviceRepository;
        this.aesEncryptionUtil = aesEncryptionUtil;
        this.mikrotikClient    = mikrotikClient;
    }

    // ── Add device ─────────────────────────────────────────────────────────

    public DeviceResponse addDevice(AddDeviceRequest request) {
        if (deviceRepository.existsByIpAddress(request.getIpAddress())) {
            throw new RuntimeException("A device with IP " + request.getIpAddress() + " already exists");
        }

        // Test connection before saving
        testConnection(request.getIpAddress(), request.getPort(), request.getUsername(), request.getPassword());

        NetworkDevice device = new NetworkDevice();
        device.setName(request.getName());
        device.setIpAddress(request.getIpAddress());
        device.setPort(request.getPort() != null ? request.getPort() : 8728);
        device.setUsername(request.getUsername());
        device.setPassword(aesEncryptionUtil.encrypt(request.getPassword())); // AES encrypt
        device.setLocation(request.getLocation());
        device.setActive(true);

        NetworkDevice saved = deviceRepository.save(device);
        return toResponse(saved);
    }

    // ── List all devices ───────────────────────────────────────────────────

    public List<DeviceResponse> getAllDevices() {
        return deviceRepository.findAll().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    public List<DeviceResponse> getActiveDevices() {
        return deviceRepository.findByActiveTrue().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    // ── Live device status from MikroTik ───────────────────────────────────

    public DeviceStatusResponse getDeviceStatus(Long deviceId) {
        NetworkDevice device = findById(deviceId);
        DeviceStatusResponse status = new DeviceStatusResponse();
        status.setDeviceId(device.getId());
        status.setName(device.getName());
        status.setIpAddress(device.getIpAddress());

        try {
            String decryptedPassword = aesEncryptionUtil.decrypt(device.getPassword());
            mikrotikClient.connect(device.getIpAddress(), device.getPort(), device.getUsername(), decryptedPassword);

            // Identity
            List<Map<String, String>> identity = mikrotikClient.executeCommand("/system/identity/print");
            if (!identity.isEmpty()) {
                status.setIdentity(identity.get(0).getOrDefault("name", ""));
            }

            // Resource (CPU, memory, uptime, version)
            List<Map<String, String>> resource = mikrotikClient.executeCommand("/system/resource/print");
            if (!resource.isEmpty()) {
                Map<String, String> res = resource.get(0);
                status.setUptime(res.getOrDefault("uptime", ""));
                status.setVersion(res.getOrDefault("version", ""));
                status.setCpuLoad(res.getOrDefault("cpu-load", "") + "%");
                status.setFreeMemory(formatBytes(res.getOrDefault("free-memory", "0")));
                status.setTotalMemory(formatBytes(res.getOrDefault("total-memory", "0")));
            }

            // Interfaces
            List<Map<String, String>> interfaces = mikrotikClient.executeCommand("/interface/print");
            status.setInterfaces(interfaces.stream()
                    .filter(i -> !"!done".equals(i.get("type")))
                    .collect(Collectors.toList()));

            // Neighbors (connected routers)
            List<Map<String, String>> neighbors = mikrotikClient.executeCommand("/ip/neighbor/print");
            status.setNeighbors(neighbors.stream()
                    .filter(n -> !"!done".equals(n.get("type")))
                    .collect(Collectors.toList()));

            status.setOnline(true);

        } catch (Exception e) {
            status.setOnline(false);
        } finally {
            mikrotikClient.disconnect();
        }

        return status;
    }

    // ── Get interfaces / router ports ──────────────────────────────────────

    public List<Map<String, String>> getDeviceInterfaces(Long deviceId) {
        NetworkDevice device = findById(deviceId);
        try {
            String decryptedPassword = aesEncryptionUtil.decrypt(device.getPassword());
            mikrotikClient.connect(device.getIpAddress(), device.getPort(), device.getUsername(), decryptedPassword);

            return mikrotikClient.executeCommand("/interface/print").stream()
                    .filter(i -> !"!done".equals(i.get("type")))
                    .collect(Collectors.toList());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    // ── Test connection ────────────────────────────────────────────────────

    public void testConnection(String ip, int port, String username, String password) {
        try {
            mikrotikClient.connect(ip, port, username, password);
        } catch (Exception e) {
            String root = e.getMessage() != null ? e.getMessage() : "connection refused";
            if (root.contains(" — ")) root = root.substring(root.lastIndexOf(" — ") + 3);
            throw new RuntimeException(
                    "Cannot reach MikroTik at " + ip + ":" + port + ". " +
                    "Ensure the device is online, API is enabled on port " + port + ", " +
                    "and credentials are correct. Detail: " + root);
        } finally {
            mikrotikClient.disconnect();
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    public NetworkDevice findById(Long id) {
        return deviceRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Device not found with id: " + id));
    }

    private DeviceResponse toResponse(NetworkDevice device) {
        return new DeviceResponse(
                device.getId(),
                device.getName(),
                device.getIpAddress(),
                device.getPort(),
                device.getLocation(),
                device.getActive(),
                device.getCreatedAt()
        );
    }

    private String formatBytes(String bytes) {
        try {
            long b = Long.parseLong(bytes);
            if (b >= 1_048_576) return (b / 1_048_576) + " MB";
            if (b >= 1_024)     return (b / 1_024)     + " KB";
            return b + " B";
        } catch (NumberFormatException e) {
            return bytes;
        }
    }
}