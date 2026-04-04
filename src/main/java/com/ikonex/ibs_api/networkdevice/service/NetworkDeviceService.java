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
        this.deviceRepository = deviceRepository;
        this.aesEncryptionUtil = aesEncryptionUtil;
        this.mikrotikClient = mikrotikClient;
    }

    // 🔥 ADD DEVICE (UPDATED)

    public DeviceResponse addDevice(AddDeviceRequest request) {

        if (deviceRepository.existsByIpAddress(request.getIpAddress())) {
            throw new RuntimeException("Device with IP already exists: " + request.getIpAddress());
        }

        // 🔥 VALIDATE BASED ON TYPE
        if ("MIKROTIK".equalsIgnoreCase(request.getDeviceType())) {
            testMikrotikConnection(request);
        }

        // (Switch validation can be added later via SNMP)

        NetworkDevice device = new NetworkDevice();

        // BASIC
        device.setName(request.getName());
        device.setIpAddress(request.getIpAddress());
        device.setPort(request.getPort() != null ? request.getPort() : 8728);
        device.setDeviceType(request.getDeviceType());

        // AUTH
        device.setUsername(request.getUsername());
        device.setPassword(
                request.getPassword() != null
                        ? aesEncryptionUtil.encrypt(request.getPassword())
                        : null
        );

        // SNMP (for switches)
        device.setSnmpCommunity(request.getSnmpCommunity());
        device.setSnmpVersion(request.getSnmpVersion() != null ? request.getSnmpVersion() : "v2c");

        // LOCATION
        device.setSite(request.getSite());
        device.setRegion(request.getRegion());
        device.setLocation(request.getLocation());

        // STATUS
        device.setActive(true);
        device.setOnline(false);

        // CAPACITY
        device.setMaxSessions(request.getMaxSessions());
        device.setCurrentSessions(0);

        // META
        device.setDescription(request.getDescription());

        NetworkDevice saved = deviceRepository.save(device);
        return toResponse(saved);
    }

    // 🔹 LIST DEVICES

    public List<DeviceResponse> getAllDevices() {
        return deviceRepository.findAll()
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    public List<DeviceResponse> getActiveDevices() {
        return deviceRepository.findByActiveTrue()
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    // 🔥 DEVICE STATUS (TYPE-AWARE)

    public DeviceStatusResponse getDeviceStatus(Long deviceId) {

        NetworkDevice device = findById(deviceId);

        DeviceStatusResponse status = new DeviceStatusResponse();
        status.setDeviceId(device.getId());
        status.setName(device.getName());
        status.setIpAddress(device.getIpAddress());
        status.setDeviceType(device.getDeviceType());

        try {
            if ("MIKROTIK".equalsIgnoreCase(device.getDeviceType())) {
                loadMikrotikStatus(device, status);
            } else if ("SWITCH".equalsIgnoreCase(device.getDeviceType())) {
                // Future: SNMP logic here
                status.setOnline(true); // placeholder
            }

        } catch (Exception e) {
            status.setOnline(false);
        }

        return status;
    }

    // 🔥 MIKROTIK STATUS LOGIC

    private void loadMikrotikStatus(NetworkDevice device, DeviceStatusResponse status) {

        try {
            String password = aesEncryptionUtil.decrypt(device.getPassword());

            mikrotikClient.connect(
                    device.getIpAddress(),
                    device.getPort(),
                    device.getUsername(),
                    password
            );

            List<Map<String, String>> identity =
                    mikrotikClient.executeCommand("/system/identity/print");

            if (!identity.isEmpty()) {
                status.setIdentity(identity.get(0).getOrDefault("name", ""));
            }
        
            List<Map<String, String>> resource =
                    mikrotikClient.executeCommand("/system/resource/print");

            if (!resource.isEmpty()) {
                Map<String, String> res = resource.get(0);
        
                status.setUptime(formatUptime(res.get("uptime")));
                status.setVersion(res.get("version"));
                status.setCpuLoad(res.get("cpu-load") + "%");

                device.setCpuLoad(res.get("cpu-load") + "%");        
                status.setUptime(formatUptime(res.get("uptime")));
                
                status.setFreeMemory(formatBytes(res.get("free-memory")));
                status.setTotalMemory(formatBytes(res.get("total-memory")));
            }
      
            status.setInterfaces(
                    mikrotikClient.executeCommand("/interface/print")
                            .stream()
                            .filter(i -> !"!done".equals(i.get("type")))
                            .collect(Collectors.toList())
            );
           
            status.setNeighbors(
                    mikrotikClient.executeCommand("/ip/neighbor/print")
                            .stream()
                            .filter(n -> !"!done".equals(n.get("type")))
                            .collect(Collectors.toList())
            );

            status.setOnline(true);

            device.setOnline(true);

        } finally {
            mikrotikClient.disconnect();
            deviceRepository.save(device);
        }
    }

    private String formatBytes(String bytesStr) {
        if (bytesStr == null) return null;
        long bytes = Long.parseLong(bytesStr);
        return (bytes / (1024 * 1024)) + " MB";
    }
    
    private String formatUptime(String raw) {
        if (raw == null || raw.isEmpty()) return null;

        StringBuilder result = new StringBuilder();

        String number = "";

        for (char c : raw.toCharArray()) {
            if (Character.isDigit(c)) {
                number += c;
            } else {
                switch (c) {
                    case 'd':
                        result.append(number).append(" day ");
                        break;
                    case 'h':
                        result.append(number).append(" hour ");
                        break;
                    case 'm':
                        result.append(number).append(" minute ");
                        break;
                    case 's':
                        result.append(number).append(" second ");
                        break;
                    case 'w':
                        result.append(number).append(" week ");
                        break;
                }
                number = "";
            }
        }

        return result.toString().trim();
    }

    public List<Map<String, String>> getDeviceInterfaces(Long deviceId) {

        NetworkDevice device = findById(deviceId);

        if (!"MIKROTIK".equalsIgnoreCase(device.getDeviceType())) {
            throw new RuntimeException("Interfaces supported only for MikroTik");
        }

        try {
            String password = aesEncryptionUtil.decrypt(device.getPassword());

            mikrotikClient.connect(
                    device.getIpAddress(),
                    device.getPort(),
                    device.getUsername(),
                    password
            );

            return mikrotikClient.executeCommand("/interface/print");

        } finally {
            mikrotikClient.disconnect();
        }
    }

    // 🔥 CONNECTION TEST (TYPE-AWARE)

    public void testMikrotikConnection(AddDeviceRequest request) {

        try {
            mikrotikClient.connect(
                    request.getIpAddress(),
                    request.getPort(),
                    request.getUsername(),
                    request.getPassword()
            );
        } catch (Exception e) {
            throw new RuntimeException("Cannot connect to MikroTik: " + e.getMessage());
        } finally {
            mikrotikClient.disconnect();
        }
    }

    // 🔹 FIND DEVICE

    public NetworkDevice findById(Long id) {
        return deviceRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Device not found: " + id));
    }

    // 🔹 RESPONSE MAPPER

    private DeviceResponse toResponse(NetworkDevice d) {
        return new DeviceResponse(
                d.getId(),
                d.getName(),
                d.getIpAddress(),
                d.getPort(),
                d.getLocation(),
                d.getActive(),
                d.getCreatedAt(),
                d.getDeviceType(),
                d.getSite(),
                d.getRegion(),
                d.getOnline(),
                d.getCpuLoad(),
                d.getUptime()
        );
    }
}