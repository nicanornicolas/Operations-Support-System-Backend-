package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.AddDeviceRequest;
import com.ikonex.ibs_api.networkdevice.dto.DeviceResponse;
import com.ikonex.ibs_api.networkdevice.dto.DeviceStatusResponse;
import com.ikonex.ibs_api.networkdevice.dto.WgPeerResponse;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;

import com.ikonex.ibs_api.networkdevice.dto.DeviceCacheData;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class NetworkDeviceService {

    private final NetworkDeviceRepository deviceRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;
    private final WireGuardService wireGuardService;
    private final ObjectMapper objectMapper;
    
    public NetworkDeviceService(NetworkDeviceRepository deviceRepository,AesEncryptionUtil aesEncryptionUtil,MikrotikClient mikrotikClient,
                                 WireGuardService wireGuardService, ObjectMapper objectMapper) 
    {
        this.deviceRepository = deviceRepository;
        this.aesEncryptionUtil = aesEncryptionUtil;
        this.mikrotikClient = mikrotikClient;
        this.wireGuardService = wireGuardService;
        this.objectMapper = objectMapper;
    }

   
    private void connectToDevice(NetworkDevice device, String password) {
        String vpnIp = device.getVpnIp();
        String lanIp = device.getIpAddress();

        if (vpnIp != null) {
            try {
                mikrotikClient.connect(vpnIp, device.getPort(), device.getUsername(), password);
                return;
            }
            catch (Exception ignored) 
            {  	
            }
        }
        mikrotikClient.connect(lanIp, device.getPort(), device.getUsername(), password);
    }


    public DeviceResponse addDevice(AddDeviceRequest request)
    {  
        Optional<NetworkDevice> existingPlaceholder = deviceRepository.findByIpAddressAndWireguardStatus(request.getIpAddress(), "PENDING");

        NetworkDevice device = existingPlaceholder.orElseGet(() -> {
            if (deviceRepository.existsByIpAddress(request.getIpAddress())) {
                throw new RuntimeException("Device with IP already exists: " + request.getIpAddress());
            }
            return new NetworkDevice();
        });
   
        if ("MIKROTIK".equalsIgnoreCase(request.getDeviceType())) {

            boolean isTunnelBased = request.getWireguardPublicKey() != null && !request.getWireguardPublicKey().isBlank();

            if (!isTunnelBased) {
                boolean reachable = false;
                try {
                    mikrotikClient.connect(
                            request.getIpAddress(),
                            request.getPort() != null ? request.getPort() : 8728,
                            request.getUsername(),
                            request.getPassword()
                    );
                    mikrotikClient.disconnect();
                    reachable = true;
                } catch (Exception ignored) {}
          
                if (reachable && device.getVpnIp() == null) {
                    try {
                        WgPeerResponse peer = wireGuardService.createPeer(request.getName());

                        mikrotikClient.connect(
                                request.getIpAddress(),
                                request.getPort() != null ? request.getPort() : 8728,
                                request.getUsername(),
                                request.getPassword()
                        );
                        mikrotikClient.configureWireguard(peer.getPublicKey(), peer.getVpnIp());
                        mikrotikClient.disconnect();

                        device.setVpnIp(peer.getVpnIp());

                    } catch (Exception ignored) {              
                    }
                }
            }         
        }
       
        device.setName(request.getName());
        device.setIpAddress(request.getIpAddress());
        device.setPort(request.getPort() != null ? request.getPort() : 8728);
        device.setDeviceType(request.getDeviceType().toUpperCase());

        device.setUsername(request.getUsername());
        device.setPassword(request.getPassword() != null ? aesEncryptionUtil.encrypt(request.getPassword()) : null);
        device.setSnmpCommunity(request.getSnmpCommunity());
        device.setSnmpVersion(request.getSnmpVersion() != null ? request.getSnmpVersion() : "v2c");
        device.setSite(request.getSite());
        device.setRegion(request.getRegion());
        device.setLocation(request.getLocation());
        device.setMaxSessions(request.getMaxSessions());
        device.setCurrentSessions(0);
        device.setDescription(request.getDescription());

      
        if (request.getWireguardPublicKey() != null
                && !request.getWireguardPublicKey().isBlank()) {
            device.setWireguardPublicKey(request.getWireguardPublicKey());
            device.setWireguardStatus("REGISTERED");
        } else if (device.getWireguardStatus() == null) {        
            device.setWireguardStatus(null);
        }
     
        device.setActive(true);
        device.setOnline(false);

        NetworkDevice saved = deviceRepository.save(device);
        return toResponse(saved);
    }

 
    public List<DeviceResponse> getAllDevices()
    {
        return deviceRepository.findAll().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    public List<DeviceResponse> getActiveDevices() 
    {
        return deviceRepository.findByActiveTrue()
                .stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    public DeviceStatusResponse getDeviceStatus(Long deviceId)
    {
        NetworkDevice device = findById(deviceId);

        try
        {
            JsonNode root = objectMapper.readTree(device.getJsonrecord());

            DeviceStatusResponse status = new DeviceStatusResponse();

            status.setDeviceId(device.getId());
            status.setName(device.getName());
            status.setIpAddress(device.getIpAddress());
            status.setDeviceType(device.getDeviceType());
            status.setIdentity(root.path("identity").asText());
            status.setUptime(root.path("uptime").asText());
            status.setVersion(root.path("version").asText());
            status.setCpuLoad(root.path("cpuLoad").asText());
            status.setFreeMemory(root.path("freeMemory").asText());
            status.setTotalMemory(root.path("totalMemory").asText());
            status.setOnline(root.path("online").asBoolean());

            return status;
        }
        catch(Exception ex)
        {
            throw new RuntimeException("Failed to read cached status for device " + deviceId,ex);
        }
    }
 
 
    public List<Map<String, String>> getDeviceInterfaces(Long deviceId)
    {
        NetworkDevice device = findById(deviceId);

        if (!"MIKROTIK".equalsIgnoreCase(device.getDeviceType())) 
        {
            throw new RuntimeException("Interfaces supported only for MikroTik");
        }
        try
        {
            String password = aesEncryptionUtil.decrypt(device.getPassword());
            connectToDevice(device, password);
            return mikrotikClient.executeCommand("/interface/print");
        }
        finally
        {
            mikrotikClient.disconnect();
        }
    }
 
    public void testMikrotikConnection(AddDeviceRequest request) {
        try 
        {
            mikrotikClient.connect(
                    request.getIpAddress(),
                    request.getPort(),
                    request.getUsername(),
                    request.getPassword()
            );
        } 
        catch (Exception e) 
        {
            throw new RuntimeException("Cannot connect to MikroTik: " + e.getMessage());
        }
        finally
        {
            mikrotikClient.disconnect();
        }
    }
  
    public NetworkDevice findById(Long id)
    {
        return deviceRepository.findById(id) .orElseThrow(() -> new RuntimeException("Device not found: " + id));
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
                    case 'd': result.append(number).append(" day "); break;
                    case 'h': result.append(number).append(" hour "); break;
                    case 'm': result.append(number).append(" minute "); break;
                    case 's': result.append(number).append(" second "); break;
                    case 'w': result.append(number).append(" week "); break;
                }
                number = "";
            }
        }
        return result.toString().trim();
    }

    private DeviceResponse toResponse(NetworkDevice d) {
        return new DeviceResponse(
                d.getId(),d.getName(),d.getIpAddress(),
                d.getPort(),d.getLocation(),d.getActive(),
                d.getCreatedAt(),d.getDeviceType(),
                d.getSite(),d.getRegion(),
                d.getOnline(),d.getCpuLoad(),d.getUptime()
        );
    }
    
    

    public void refreshDeviceCache(NetworkDevice device)
    {
        DeviceCacheData cache = new DeviceCacheData();

        try
        {
            String password = aesEncryptionUtil.decrypt(device.getPassword());
            connectToDevice(device,password);
            List<Map<String,String>> identity = mikrotikClient.executeCommand("/system/identity/print");

            if(!identity.isEmpty())
            {
                cache.setIdentity(identity.get(0).getOrDefault("name",""));
            }

            List<Map<String,String>> resource = mikrotikClient.executeCommand("/system/resource/print");

            if(!resource.isEmpty())
            {
                Map<String,String> res = resource.get(0);
                cache.setUptime(formatUptime(res.get("uptime")));
                cache.setVersion(res.get("version"));
                cache.setCpuLoad(res.get("cpu-load")+"%");
                cache.setFreeMemory(formatBytes(res.get("free-memory")));
                cache.setTotalMemory(formatBytes(res.get("total-memory")));
                device.setCpuLoad(res.get("cpu-load")+"%");
            }

            cache.setInterfaces(mikrotikClient.executeCommand("/interface/print")
                    .stream()
                    .filter(i -> !"!done".equals(i.get("type")))
                    .collect(Collectors.toList())
            );

            cache.setNeighbors(
                mikrotikClient.executeCommand("/ip/neighbor/print")
                    .stream()
                    .filter(n -> !"!done".equals(n.get("type")))
                    .collect(Collectors.toList())
            );
            cache.setOnline(true);
            device.setOnline(true);
        }
        catch(Exception ex)
        {
            cache.setOnline(false);
            device.setOnline(false);
        }
        finally
        {
            mikrotikClient.disconnect();
        }

        try
        {
            device.setJsonrecord(objectMapper.writeValueAsString(cache));
            deviceRepository.save(device);
        }
        catch(Exception ex)
        {
            ex.printStackTrace();
        }
    }
    
    
    public List<Map<String,String>> getDeviceInterfacesNew(Long deviceId)
    {
        NetworkDevice device = findById(deviceId);

        try
        {
            JsonNode root = objectMapper.readTree(device.getJsonrecord());
            return objectMapper.convertValue(root.get("interfaces"),
                new TypeReference<List<Map<String,String>>>() {}
            );
        }
        catch(Exception ex)
        {
            throw new RuntimeException(ex);
        }
    }
}