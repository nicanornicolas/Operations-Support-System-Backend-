package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.dto.AddDeviceRequest;
import com.ikonex.ibs_api.networkdevice.dto.UpdateDeviceRequest;
import com.ikonex.ibs_api.networkdevice.dto.DeviceResponse;
import com.ikonex.ibs_api.networkdevice.dto.DeviceStatusResponse;
import com.ikonex.ibs_api.networkdevice.dto.DeviceActivityItem;
import com.ikonex.ibs_api.networkdevice.dto.DeviceHealthSummary;
import com.ikonex.ibs_api.networkdevice.dto.WgPeerResponse;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.enums.DeviceType;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import lombok.extern.slf4j.Slf4j;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.http.HttpStatus;

import com.ikonex.ibs_api.networkdevice.dto.DeviceCacheData;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@Slf4j
public class NetworkDeviceService {

    private final NetworkDeviceRepository deviceRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MikrotikClient mikrotikClient;
    private final WireGuardService wireGuardService;
    private final ObjectMapper objectMapper;
    private final SnmpTelemetryService snmpTelemetryService;
    private final DeviceHealthService deviceHealthService;
    private final HotspotSessionRepository hotspotSessionRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final ProvisioningSessionRepository provisioningSessionRepository;
    private final TunnelSettings tunnelSettings;
    private final com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator tunnelIpAllocator;
    private final com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository networkRouterRepository;
    /** Set by Spring; absent where the service is built by hand, and then outages are left as they are. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    public NetworkDeviceService(NetworkDeviceRepository deviceRepository,
                                AesEncryptionUtil aesEncryptionUtil,
                                MikrotikClient mikrotikClient,
                                WireGuardService wireGuardService,
                                ObjectMapper objectMapper,
                                SnmpTelemetryService snmpTelemetryService,
                                DeviceHealthService deviceHealthService,
                                HotspotSessionRepository hotspotSessionRepository,
                                PppoeAccountRepository pppoeAccountRepository,
                                ProvisioningSessionRepository provisioningSessionRepository,
                                TunnelSettings tunnelSettings,
                                com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator tunnelIpAllocator,
                                com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository networkRouterRepository) {
        this.deviceRepository = deviceRepository;
        this.aesEncryptionUtil = aesEncryptionUtil;
        this.mikrotikClient = mikrotikClient;
        this.wireGuardService = wireGuardService;
        this.objectMapper = objectMapper;
        this.snmpTelemetryService = snmpTelemetryService;
        this.deviceHealthService = deviceHealthService;
        this.hotspotSessionRepository = hotspotSessionRepository;
        this.pppoeAccountRepository = pppoeAccountRepository;
        this.provisioningSessionRepository = provisioningSessionRepository;
        this.tunnelSettings = tunnelSettings;
        this.tunnelIpAllocator = tunnelIpAllocator;
        this.networkRouterRepository = networkRouterRepository;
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
        DeviceType deviceType = parseDeviceType(request.getDeviceType(), "addDevice");
        Optional<NetworkDevice> existingPlaceholder = deviceRepository.findByIpAddressAndWireguardStatus(request.getIpAddress(), "PENDING");

        NetworkDevice device = existingPlaceholder.orElseGet(() -> {
            if (deviceRepository.existsByIpAddress(request.getIpAddress())) {
                throw new RuntimeException("Device with IP already exists: " + request.getIpAddress());
            }
            return new NetworkDevice();
        });
   
        if (deviceType == DeviceType.MIKROTIK) {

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
       
        String stationId = request.getStationId() != null ? request.getStationId() : (com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser() != null ? com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser().getStationId() : null);
        String companyId = request.getCompanyId() != null ? request.getCompanyId() : (com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser() != null ? com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser().getCompanyId() : null);

        device.setName(request.getName());
        device.setIpAddress(request.getIpAddress());
        device.setPort(request.getPort() != null ? request.getPort() : 8728);
        device.setDeviceType(deviceType.name());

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
        device.setCreatedAt(LocalDateTime.now());
        device.setStationId(stationId);
        device.setCompanyId(companyId);
        device.setCoaSecret(request.getCoaSecret());

      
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

    @Transactional
    public DeviceResponse updateDevice(Long id, UpdateDeviceRequest request) {
        NetworkDevice device = deviceRepository.findById(id)
                .orElseThrow(() -> new ApiException("Device not found with id: " + id, HttpStatus.NOT_FOUND));
        
        if (request.getName() != null) {
            device.setName(request.getName());
        }
        if (request.getIpAddress() != null) {
            device.setIpAddress(request.getIpAddress());
        }
        if (request.getPort() != null) {
            device.setPort(request.getPort());
        }
        if (request.getDeviceType() != null) {
            DeviceType deviceType = parseDeviceType(request.getDeviceType(), "updateDevice");
            device.setDeviceType(deviceType.name());
        }
        if (request.getUsername() != null) {
            device.setUsername(request.getUsername());
        }
        if (request.getPassword() != null && !request.getPassword().trim().isEmpty()) {
            device.setPassword(aesEncryptionUtil.encrypt(request.getPassword()));
        }
        if (request.getSnmpCommunity() != null) {
            device.setSnmpCommunity(request.getSnmpCommunity());
        }
        if (request.getSnmpVersion() != null) {
            device.setSnmpVersion(request.getSnmpVersion());
        }
        if (request.getSite() != null) {
            device.setSite(request.getSite());
        }
        if (request.getRegion() != null) {
            device.setRegion(request.getRegion());
        }
        if (request.getLocation() != null) {
            device.setLocation(request.getLocation());
        }
        if (request.getMaxSessions() != null) {
            device.setMaxSessions(request.getMaxSessions());
        }
        if (request.getDescription() != null) {
            device.setDescription(request.getDescription());
        }
        if (request.getCoaSecret() != null) {
            device.setCoaSecret(request.getCoaSecret());
        }
        
        NetworkDevice updatedDevice = deviceRepository.save(device);
        return toResponse(updatedDevice);
    }

    static final String STATUS_RETIRED = "RETIRED";

    /**
     * An outage still open for a router that is being removed can never end by itself: the
     * router will not answer again. It is closed here, with nothing to give back for it,
     * the same way an operator closes one by hand.
     */
    private void closeOpenOutages(Long deviceId,
                                  java.util.List<com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter> companions) {
        if (jdbcTemplate == null) {
            return;
        }
        java.util.Set<Long> routerIds = new java.util.LinkedHashSet<>();
        companions.forEach(router -> routerIds.add(router.getIdxno()));
        routerIds.addAll(jdbcTemplate.queryForList(
                "SELECT router_id FROM network_device WHERE id = ? AND router_id IS NOT NULL", Long.class, deviceId));
        for (Long routerId : routerIds) {
            int closed = jdbcTemplate.update("""
                    UPDATE network_outages
                       SET status = 'RESOLVED', resolved_at = (now() AT TIME ZONE 'Africa/Nairobi'),
                           updated_at = (now() AT TIME ZONE 'Africa/Nairobi'), closed_by = 'router removed',
                           credit_status = 'NOT_ELIGIBLE', credit_decided_at = now(), credit_decided_by = 'router removed'
                     WHERE router_idxno = ? AND status = 'IN_PROGRESS'
                    """, routerId);
            if (closed > 0) {
                log.info("Closed {} open outage(s) of removed router {}", closed, routerId);
            }
        }
    }

    /**
     * Removes a router. One that customers have used (hotspot sessions point at it) is
     * RETIRED instead of deleted: its record stays for the history, hidden from the router
     * list, and its name, tunnel address and WireGuard peer are freed, so the same name can
     * be registered again as a new router. A router with no history is deleted outright.
     */
    @Transactional
    public Map<String, Object> deleteDevice(Long id) {
        NetworkDevice device = deviceRepository.findById(id)
                .orElseThrow(() -> new ApiException("Device not found with id: " + id, HttpStatus.NOT_FOUND));

        // Active PPPoE customers still dial in through this router: it cannot go while they do.
        // Inactive accounts are history and make the router retire (owner, 2026-11-11).
        long activePppoe = pppoeAccountRepository.countByNetworkDeviceIdAndIsActiveTrue(id);
        if (activePppoe > 0) {
            throw new ApiException(device.getName() + " still serves " + activePppoe + " active PPPoE customer(s). "
                    + "Move them to another router or deactivate them first.", HttpStatus.CONFLICT);
        }
        long pppoeAccountCount = pppoeAccountRepository.countByNetworkDeviceId(id);

        String name = device.getName();
        String address = device.getIpAddress();
        String tunnelAddress = device.getVpnIp() != null && !device.getVpnIp().isBlank() ? device.getVpnIp() : address;
        boolean retire = hotspotSessionRepository.countByDeviceId(id) > 0 || pppoeAccountCount > 0;

        String publicKey = device.getWireguardPublicKey();
        if (publicKey != null && !publicKey.isBlank()) {
            wireGuardService.removePeer(publicKey);
        }
        // Tunnels of this router's earlier commands go too, while their keys are still on record:
        // a record that lost its key (written over before 2026-10-20) would otherwise leave its
        // tunnel on the server for good, since a key with no record is never removed.
        for (var session : provisioningSessionRepository.findByDeviceIdAndStatusIn(id, java.util.List.of(
                com.ikonex.ibs_api.networkdevice.entity.ProvisioningSessionStatus.values()))) {
            String sessionKey = session.getWireguardPublicKey();
            if (sessionKey != null && !sessionKey.isBlank() && !sessionKey.equals(publicKey)) {
                try {
                    wireGuardService.removePeer(sessionKey);
                } catch (RuntimeException ex) {
                    log.warn("[WireGuard] Tunnel of an earlier command of {} not removed: {}", device.getName(), ex.getMessage());
                }
            }
        }
        provisioningSessionRepository.deleteByDeviceId(id);

        // the router record kept beside a zero-touch device carries the same tunnel address
        java.util.List<com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter> companions =
                device.getVpnIp() == null || device.getVpnIp().isBlank() ? java.util.List.of()
                        : networkRouterRepository.findByVpnIpAndCompanyId(device.getVpnIp(), device.getCompanyId());

        if (retire) {
            String retiredMark = " (retired #" + id + ")";
            device.setActive(false);
            device.setOnline(false);
            device.setWireguardPublicKey(null);
            device.setWireguardStatus(STATUS_RETIRED);
            device.setVpnIp(null);
            if (address != null && !address.contains("(retired")) {
                device.setIpAddress(address + retiredMark);      // ip_address is unique: free the address
            }
            if (name != null && !name.endsWith("-RETIRED")) {
                String retiredName = name + "-RETIRED";
                device.setName(deviceRepository.findByNameAndCompanyId(retiredName, device.getCompanyId()).isPresent()
                        ? retiredName + "-" + id : retiredName);
            }
            deviceRepository.saveAndFlush(device);
        } else {
            deviceRepository.delete(device);
            deviceRepository.flush();
        }
        // either way the companion record stops holding the tunnel address
        String companionMark = " (retired #" + id + ")";
        for (var router : companions) {
            router.setStatus(false);
            router.setNodeStatus(STATUS_RETIRED);
            router.setWireguardEnabled(false);
            router.setVpnIp(null);
            if (router.getIpAddress() != null && !router.getIpAddress().contains("(retired")) {
                router.setIpAddress(router.getIpAddress() + companionMark);
            }
            networkRouterRepository.saveAndFlush(router);
        }
        tunnelIpAllocator.release(tunnelAddress);
        closeOpenOutages(id, companions);

        Map<String, Object> result = new java.util.HashMap<>();
        result.put("id", id);
        result.put("name", name);
        result.put("ipAddress", address);
        result.put("retired", retire);
        return result;
    }

    @Transactional
    public DeviceResponse deactivateDevice(Long id) {
        NetworkDevice device = deviceRepository.findById(id)
                .orElseThrow(() -> new ApiException("Device not found with id: " + id, HttpStatus.NOT_FOUND));

        device.setActive(false);
        NetworkDevice updatedDevice = deviceRepository.save(device);
        return toResponse(updatedDevice);
    }

    public List<DeviceResponse> bulkImportJson(List<AddDeviceRequest> requests) {
        return requests.stream().map(this::addDevice).collect(Collectors.toList());
    }

    public List<DeviceResponse> bulkImportCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            throw new RuntimeException("CSV content is required");
        }
        String[] lines = csv.split("\\R");
        if (lines.length < 2) {
            throw new RuntimeException("CSV must include a header row and at least one device row");
        }
        List<String> headers = parseCsvLine(lines[0]);
        List<AddDeviceRequest> requests = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isBlank()) continue;
            List<String> values = parseCsvLine(lines[i]);
            AddDeviceRequest request = new AddDeviceRequest();
            for (int c = 0; c < headers.size() && c < values.size(); c++) {
                applyCsvValue(request, headers.get(c), values.get(c));
            }
            requests.add(request);
        }
        return bulkImportJson(requests);
    }

    public DeviceHealthSummary getHealthSummary() {
        List<NetworkDevice> devices = scopedDevices(false);
        long total = devices.size();
        long online = devices.stream().filter(d -> Boolean.TRUE.equals(d.getOnline())).count();
        return DeviceHealthSummary.builder()
                .totalDevices(total)
                .activeDevices(devices.stream().filter(d -> Boolean.TRUE.equals(d.getActive())).count())
                .onlineDevices(online)
                .offlineDevices(total - online)
                .mikrotikDevices(countByType(devices, DeviceType.MIKROTIK))
                .ciscoDevices(countByType(devices, DeviceType.CISCO))
                .ubiquitiDevices(countByType(devices, DeviceType.UBIQUITI))
                .otherDevices(countByType(devices, DeviceType.OTHER))
                .build();
    }

    private static long countByType(List<NetworkDevice> devices, DeviceType type) {
        return devices.stream().filter(d -> type.name().equalsIgnoreCase(d.getDeviceType())).count();
    }

    public List<DeviceActivityItem> getDeviceActivityTimeline(Long deviceId) {
        NetworkDevice device = findById(deviceId);
        List<DeviceActivityItem> activity = new ArrayList<>();
        if (device.getCreatedAt() != null) {
            activity.add(DeviceActivityItem.builder()
                    .timestamp(device.getCreatedAt())
                    .type("CREATED")
                    .description("Device added")
                    .build());
        }
        if (device.getLastCheckedAt() != null) {
            activity.add(DeviceActivityItem.builder()
                    .timestamp(device.getLastCheckedAt())
                    .type("HEALTH_CHECK")
                    .description("Device health checked")
                    .build());
        }
        if (device.getLastSeenAt() != null) {
            activity.add(DeviceActivityItem.builder()
                    .timestamp(device.getLastSeenAt())
                    .type("LAST_SEEN")
                    .description("Device was last seen online")
                    .build());
        }
        return activity.stream()
                .sorted((left, right) -> right.getTimestamp().compareTo(left.getTimestamp()))
                .collect(Collectors.toList());
    }

 
    public List<DeviceResponse> getAllDevices() {
        return scopedDevices(false).stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    public List<DeviceResponse> getActiveDevices() {
        return scopedDevices(true).stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    /**
     * Device inventory visible to the caller.
     * Scoped by SecurityUtils.currentDataScope(): SYSADMIN/ADMIN see the company
     * selected in the dashboard switcher or every company; company admins (01/02)
     * their company; other staff their station (else company); no company -> nothing.
     */
    private List<NetworkDevice> scopedDevices(boolean activeOnly) {
        com.ikonex.ibs_api.security.SecurityUtils.DataScope scope =
                com.ikonex.ibs_api.security.SecurityUtils.currentDataScope();
        return switch (scope.level()) {
            case ALL -> activeOnly ? deviceRepository.findByActiveTrue() : deviceRepository.findAll();
            case COMPANY -> activeOnly
                    ? deviceRepository.findByActiveTrueAndCompanyIdIgnoreCase(scope.companyId())
                    : deviceRepository.findByCompanyIdIgnoreCase(scope.companyId());
            case STATION -> activeOnly
                    ? deviceRepository.findByActiveTrueAndStationIdAndCompanyId(scope.stationId(), scope.companyId())
                    : deviceRepository.findByStationIdAndCompanyId(scope.stationId(), scope.companyId());
            case NONE -> {
                // Fail closed: an account without a company never sees device inventory.
                log.warn("[SECURITY] Device list denied for user '{}' — no company scope.",
                        com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername());
                yield List.of();
            }
        };
    }

    public DeviceStatusResponse getDeviceStatus(Long deviceId)
    {
        NetworkDevice device = findById(deviceId);

        if (device.getJsonrecord() == null || device.getJsonrecord().isBlank()) {
            return defaultOfflineStatus(device);
        }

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
            status.setApiAuthenticated(Boolean.TRUE.equals(device.getApiAuthenticated()));
            status.setHealthDetail(device.getHealthDetail());
            status.setLastCheckedAt(device.getLastCheckedAt());
            status.setLastSeenAt(device.getLastSeenAt());
            status.setWanRxMbps(root.path("wanRxMbps").asDouble(0.0));
            status.setWanTxMbps(root.path("wanTxMbps").asDouble(0.0));
            status.setLanRxMbps(root.path("lanRxMbps").asDouble(0.0));
            status.setLanTxMbps(root.path("lanTxMbps").asDouble(0.0));

            return status;
        }
        catch(Exception ex)
        {
            throw new RuntimeException("Failed to read cached status for device " + deviceId,ex);
        }
    }

    private DeviceStatusResponse defaultOfflineStatus(NetworkDevice device) {
        DeviceStatusResponse status = new DeviceStatusResponse();
        status.setDeviceId(device.getId());
        status.setName(device.getName());
        status.setIpAddress(device.getIpAddress());
        status.setDeviceType(device.getDeviceType());
        status.setIdentity(device.getName());
        status.setUptime("");
        status.setVersion("");
        status.setCpuLoad("");
        status.setFreeMemory("");
        status.setTotalMemory("");
        status.setOnline(Boolean.TRUE.equals(device.getOnline()));
        status.setApiAuthenticated(Boolean.TRUE.equals(device.getApiAuthenticated()));
        status.setHealthDetail(device.getHealthDetail());
        status.setLastCheckedAt(device.getLastCheckedAt());
        status.setLastSeenAt(device.getLastSeenAt());
        return status;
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
        NetworkDevice device = deviceRepository.findById(id) .orElseThrow(() -> new RuntimeException("Device not found: " + id));
        assertDeviceScopeAccess(device);
        return device;
    }

    /**
     * Track 2 (L4) — authorize-on-use for device reads/writes by id.
     * SYSADMIN/ADMIN/01/02 bypass; roles 03–05 must own the device via the
     * effective company scope (SYSADMIN-selected TenantContext, else JWT claims)
     * and the station claim when present.
     */
    private void assertDeviceScopeAccess(NetworkDevice device) {
        if (com.ikonex.ibs_api.security.SecurityUtils.isPlatformAdmin()) {
            // Admins act across companies only while "All companies" is selected.
            String selectedCompany = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
            if (selectedCompany != null && !selectedCompany.equalsIgnoreCase(device.getCompanyId())) {
                throw new ApiException("Device not found", HttpStatus.NOT_FOUND);
            }
            return;
        }
        com.ikonex.ibs_api.security.jwt.UserPrincipal user =
                com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser();
        if (user == null) {
            throw new ApiException("Not authenticated.", HttpStatus.FORBIDDEN);
        }
        String effectiveCompany = com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
        if (effectiveCompany == null || effectiveCompany.isBlank()) {
            effectiveCompany = user.getCompanyId();
        }
        if (effectiveCompany == null || !effectiveCompany.equalsIgnoreCase(device.getCompanyId())) {
            log.warn("[SECURITY] Cross-tenant device access attempt on device {} by user '{}'.",
                    device.getId(), user.getUsername());
            throw new ApiException("Access denied: device is not in your company scope", HttpStatus.FORBIDDEN);
        }
        if (com.ikonex.ibs_api.security.SecurityUtils.currentDataScope().level()
                    == com.ikonex.ibs_api.security.SecurityUtils.ScopeLevel.STATION
                && device.getStationId() != null
                && !user.getStationId().equalsIgnoreCase(String.valueOf(device.getStationId()))) {
            log.warn("[SECURITY] Cross-station device access attempt on device {} by user '{}'.",
                    device.getId(), user.getUsername());
            throw new ApiException("Access denied: device does not belong to your station", HttpStatus.FORBIDDEN);
        }
    }

    private DeviceType parseDeviceType(String value, String operation) {
        if (value == null || value.isBlank()) {
            return DeviceType.MIKROTIK; // Safe default for ISP edge nodes
        }
        String normalized = value.trim().toUpperCase();

        // Map common frontend synonyms
        if (normalized.equals("ROUTER") || normalized.equals("MIKROTIK") || normalized.equals("ROUTEROS")) {
            return DeviceType.MIKROTIK;
        } else if (normalized.equals("SWITCH") || normalized.equals("CISCO")) {
            return DeviceType.CISCO;
        } else if (normalized.equals("AP") || normalized.equals("ACCESS_POINT") || normalized.equals("UBIQUITI")) {
            return DeviceType.UBIQUITI;
        }

        try {
            return DeviceType.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            log.error("Unknown deviceType '{}' during {}; defaulting to MIKROTIK - verify the value is intended", value, operation);
            return DeviceType.MIKROTIK;
        }
    }

    private List<String> parseCsvLine(String line) {
        List<String> values = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (ch == ',' && !quoted) {
                values.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        values.add(current.toString().trim());
        return values;
    }

    private void applyCsvValue(AddDeviceRequest request, String rawHeader, String value) {
        String header = rawHeader == null ? "" : rawHeader.trim().toLowerCase();
        if (value != null && value.isBlank()) value = null;
        switch (header) {
            case "name" -> request.setName(value);
            case "ipaddress", "ip_address" -> request.setIpAddress(value);
            case "port" -> request.setPort(value != null ? Integer.valueOf(value) : null);
            case "devicetype", "device_type" -> request.setDeviceType(value);
            case "username" -> request.setUsername(value);
            case "password" -> request.setPassword(value);
            case "snmpcommunity", "snmp_community" -> request.setSnmpCommunity(value);
            case "snmpversion", "snmp_version" -> request.setSnmpVersion(value);
            case "site" -> request.setSite(value);
            case "region" -> request.setRegion(value);
            case "location" -> request.setLocation(value);
            case "maxsessions", "max_sessions" -> request.setMaxSessions(value != null ? Integer.valueOf(value) : null);
            case "description" -> request.setDescription(value);
            case "wireguardpublickey", "wireguard_public_key" -> request.setWireguardPublicKey(value);
            case "stationid", "station_id" -> request.setStationId(value);
            case "companyid", "company_id" -> request.setCompanyId(value);
            default -> {
            }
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

    private DeviceResponse toResponse(NetworkDevice device) {
        DeviceResponse response = new DeviceResponse(
                device.getId(),
                device.getName(),
                device.getIpAddress(),
                device.getPort(),
                device.getLocation(),
                device.getActive(),
                device.getCreatedAt(),
                device.getDeviceType(),
                device.getSite(),
                device.getRegion(),
                device.getOnline(),
                device.getCpuLoad(),
                device.getUptime(),
                device.getStationId(),
                device.getCompanyId(),
                device.getCoaSecret()
        );
        response.setHealth(device.getApiAuthenticated(), device.getHealthDetail(),
                device.getLastCheckedAt(), device.getLastSeenAt());
        response.setTunnel(device.getWinboxTunnelPort(), device.getWebfigProxyEnabled(),
                device.getTunnelExpiresAt());
        boolean tunnelEnabled = tunnelSettings.isEnabled();
        String winboxTunnelAddress = tunnelEnabled && device.getWinboxTunnelPort() != null
                ? tunnelSettings.getPublicIp() + ":" + device.getWinboxTunnelPort()
                : null;
        String webConsoleUrl = tunnelEnabled
                && Boolean.TRUE.equals(device.getWebfigProxyEnabled())
                && device.getId() != null
                ? "https://webfig-" + device.getId() + "." + tunnelSettings.getWebfigHostSuffix() + "/"
                : null;
        response.setTunnelEndpoints(winboxTunnelAddress, webConsoleUrl);
        return response;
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

            pollSnmpThroughput(device, cache);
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

    /**
     * Polls WAN and LAN interface throughput over SNMP (64-bit HC counters) and
     * writes the Mbps values onto both the cache snapshot and the device row.
     * Never throws: SNMP failures leave the values at 0.0 and never break the
     * surrounding RouterOS cache refresh.
     */
    private void pollSnmpThroughput(NetworkDevice device, DeviceCacheData cache)
    {
        try
        {
            String community = device.getSnmpCommunity();
            if (community == null || community.isBlank())
            {
                return; // SNMP not configured for this device
            }

            String pollIp = device.getVpnIp() != null ? device.getVpnIp() : device.getIpAddress();
            int wanIfIndex = device.getWanIfIndex() != null ? device.getWanIfIndex() : 1;
            int lanIfIndex = device.getLanIfIndex() != null ? device.getLanIfIndex() : 2;

            SnmpTelemetryService.ThroughputResult wan =
                    snmpTelemetryService.pollInterfaceMbps(device.getId(), pollIp, wanIfIndex, community);
            SnmpTelemetryService.ThroughputResult lan =
                    snmpTelemetryService.pollInterfaceMbps(device.getId(), pollIp, lanIfIndex, community);

            cache.setWanRxMbps(wan.rxMbps());
            cache.setWanTxMbps(wan.txMbps());
            cache.setLanRxMbps(lan.rxMbps());
            cache.setLanTxMbps(lan.txMbps());

            device.setWanRxMbps(wan.rxMbps());
            device.setWanTxMbps(wan.txMbps());
            device.setLanRxMbps(lan.rxMbps());
            device.setLanTxMbps(lan.txMbps());
        }
        catch (Exception ex)
        {
            log.warn("SNMP throughput poll failed for device {}: {}", device.getId(), ex.getMessage());
        }
    }
    
    
    public List<Map<String,String>> getDeviceInterfacesNew(Long deviceId)
    {
        NetworkDevice device = findById(deviceId);

        if (!DeviceType.MIKROTIK.name().equalsIgnoreCase(device.getDeviceType())) {
            throw new ApiException("Interfaces supported only for MikroTik devices", HttpStatus.BAD_REQUEST);
        }

        if (device.getJsonrecord() == null || device.getJsonrecord().isBlank()) {
            return List.of();
        }

        try
        {
            JsonNode root = objectMapper.readTree(device.getJsonrecord());
            JsonNode interfaces = root.get("interfaces");
            if (interfaces == null || interfaces.isNull()) {
                return List.of();
            }
            List<Map<String, String>> response = objectMapper.convertValue(interfaces,
                new TypeReference<List<Map<String,String>>>() {}
            );
            return response != null ? response : List.of();
        }
        catch(Exception ex)
        {
            throw new ApiException("Failed to read cached interfaces for device " + deviceId, HttpStatus.BAD_REQUEST);
        }
    }
}
