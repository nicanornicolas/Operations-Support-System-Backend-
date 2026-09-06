package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.infrastructure.dto.*;
import com.ikonex.ibs_api.network.infrastructure.entity.*;
import com.ikonex.ibs_api.network.infrastructure.repository.*;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClientManager;
import com.ikonex.ibs_api.networkdevice.client.MikrotikConnection;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class InfrastructureServiceImpl implements InfrastructureService {

    private final RegionRepository regionRepository;
    private final LocationRepository locationRepository;
    private final StationRepository stationRepository;
    private final MikrotikClientManager mikrotikClientManager;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final NetworkRouterRepository networkRouterRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final RouterNamingService routerNamingService;

    @Override
    public RegionResponse createRegion(RegionRequest request) {
        if (regionRepository.existsByRegionCode(request.getRegionCode())) {
            throw new ApiException("Region code '" + request.getRegionCode() + "' already exists", HttpStatus.CONFLICT);
        }
        Region region = Region.builder()
                .regionCode(request.getRegionCode().toUpperCase().trim())
                .name(request.getName().trim())
                .description(request.getDescription())
                .build();
        return mapToRegionResponse(regionRepository.save(region), false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RegionResponse> getAllRegions(boolean tree) {
        if (tree) {
            return regionRepository.findAllActiveWithChildNodes().stream()
                    .map(r -> mapToRegionResponse(r, true))
                    .collect(Collectors.toList());
        }
        return regionRepository.findAll().stream()
                .map(r -> mapToRegionResponse(r, false))
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public RegionResponse getRegionById(Long id) {
        Region region = regionRepository.findById(id)
                .orElseThrow(() -> new ApiException("Region not found with ID: " + id, HttpStatus.NOT_FOUND));
        return mapToRegionResponse(region, true);
    }

    @Override
    public void deleteRegion(Long id) {
        Region region = regionRepository.findById(id)
                .orElseThrow(() -> new ApiException("Region not found", HttpStatus.NOT_FOUND));
        if (!region.getLocations().isEmpty()) {
            throw new ApiException("Cannot delete region. It contains active locations.", HttpStatus.CONFLICT);
        }
        regionRepository.delete(region);
    }

    @Override
    public LocationResponse createLocation(LocationRequest request) {
        Region region = regionRepository.findById(request.getRegionIdxno())
                .orElseThrow(() -> new ApiException("Target Region not found with ID: " + request.getRegionIdxno(), HttpStatus.NOT_FOUND));

        Location location = Location.builder()
                .region(region)
                .name(request.getName().trim())
                .latitude(request.getLatitude())
                .longitude(request.getLongitude())
                .build();
        return mapToLocationResponse(locationRepository.save(location), false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LocationResponse> getLocationsByRegion(Long regionId) {
        return locationRepository.findByRegionIdxno(regionId).stream()
                .map(l -> mapToLocationResponse(l, true))
                .collect(Collectors.toList());
    }

    @Override
    public void deleteLocation(Long id) {
        Location location = locationRepository.findById(id)
                .orElseThrow(() -> new ApiException("Location not found", HttpStatus.NOT_FOUND));
        if (!location.getStations().isEmpty()) {
            throw new ApiException("Cannot delete location. It contains active stations.", HttpStatus.CONFLICT);
        }
        locationRepository.delete(location);
    }

    @Override
    public StationResponse createStation(StationRequest request) {
        Location location = locationRepository.findById(request.getLocationIdxno())
                .orElseThrow(() -> new ApiException("Target Location not found with ID: " + request.getLocationIdxno(), HttpStatus.NOT_FOUND));

        Station station = Station.builder()
                .location(location)
                .name(request.getName().trim())
                .powerType(request.getPowerType() != null ? request.getPowerType().toUpperCase() : "GRID")
                .backhaulType(request.getBackhaulType() != null ? request.getBackhaulType().toUpperCase() : "FIBER")
                .build();
        return mapToStationResponse(stationRepository.save(station));
    }

    @Override
    @Transactional(readOnly = true)
    public List<StationResponse> getStationsByLocation(Long locationId) {
        return stationRepository.findByLocationIdxno(locationId).stream()
                .map(this::mapToStationResponse)
                .collect(Collectors.toList());
    }

    @Override
    public void deleteStation(Long id) {
        Station station = stationRepository.findById(id)
                .orElseThrow(() -> new ApiException("Station not found", HttpStatus.NOT_FOUND));
        stationRepository.delete(station);
    }

    @Override
    public RouterValidationResponse validateRouterConnectivity(RouterConnectionRequest request) {
        try (MikrotikConnection conn = mikrotikClientManager.openConnectionPlaintext(
                request.getIpAddress(), request.getPort(), request.getUsername(), request.getPassword())) {

            List<Map<String, String>> identityResult = conn.executeCommand("/system/identity/print");
            String identity = identityResult.isEmpty() ? "Unknown MikroTik" : identityResult.get(0).get("name");

            List<Map<String, String>> resourceResult = conn.executeCommand("/system/resource/print");
            if (resourceResult.isEmpty()) {
                throw new ApiException("Authenticated successfully but failed to query system resources.", HttpStatus.BAD_GATEWAY);
            }

            Map<String, String> resources = resourceResult.get(0);

            List<Map<String, String>> rbResult = conn.executeCommand("/system/routerboard/print");
            String serialNumber = rbResult.isEmpty() ? "N/A" : rbResult.get(0).get("serial-number");

            return RouterValidationResponse.builder()
                    .identity(identity)
                    .model(resources.getOrDefault("board-name", "Unknown Model"))
                    .architecture(resources.getOrDefault("architecture-name", "Unknown CPU"))
                    .routerosVersion(resources.getOrDefault("version", "Unknown OS"))
                    .serialNumber(serialNumber)
                    .cpu(resources.getOrDefault("cpu", "Unknown"))
                    .cpuCount(resources.getOrDefault("cpu-count", "1"))
                    .totalMemory(resources.getOrDefault("total-memory", "0"))
                    .freeMemory(resources.getOrDefault("free-memory", "0"))
                    .build();

        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("Hardware connection failed: " + e.getMessage(), HttpStatus.BAD_REQUEST);
        }
    }

    @Override
    @Transactional
    public NetworkRouter onboardRouter(RouterOnboardRequest request) {
        Station station = stationRepository.findById(request.getStationIdxno())
                .orElseThrow(() -> new ApiException("Target Station POP not found", HttpStatus.NOT_FOUND));

        RouterConnectionRequest testConn = RouterConnectionRequest.builder()
                .ipAddress(request.getIpAddress())
                .port(request.getPort())
                .username(request.getUsername())
                .password(request.getPassword())
                .build();

        RouterValidationResponse hardwareInfo = validateRouterConnectivity(testConn);

        try {
            String encryptedPassword = aesEncryptionUtil.encrypt(request.getPassword());

            // ── Standardized asset naming (RTR-<CO>-<STN>-<SEQ>) ────────────────
            String assetCode = routerNamingService.generateAssetCode(
                    request.getRouterName(), request.getCompanyCode(), station.getName(),
                    networkRouterRepository.findAll());
            String friendlyLabel = routerNamingService.friendlyLabel(
                    request.getRouterName() != null && !request.getRouterName().isBlank()
                            ? request.getRouterName() : hardwareInfo.getIdentity(),
                    station.getName());

            // ── Write #1: network_device (authoritative monitoring/SNMP table) ──
            NetworkDevice device = networkDeviceRepository.findByIpAddress(request.getIpAddress())
                    .orElseGet(NetworkDevice::new);
            device.setName(assetCode);
            device.setDescription(friendlyLabel);
            device.setIpAddress(request.getIpAddress());
            device.setPort(request.getPort() != null ? request.getPort() : 8728);
            device.setDeviceType("ROUTER");
            device.setUsername(request.getUsername());
            device.setPassword(encryptedPassword);
            device.setActive(true);
            device.setOnline(true);
            device.setApiAuthenticated(true);
            device.setStationId(station.getLocation() != null
                    ? String.valueOf(station.getLocation().getIdxno())
                    : null);
            device.setCompanyId(request.getCompanyCode() != null && !request.getCompanyCode().isBlank()
                    ? request.getCompanyCode() : "CMP-BDK-001");
            device.setLastCheckedAt(LocalDateTime.now());
            device.setLastSeenAt(LocalDateTime.now());
            networkDeviceRepository.save(device);

            // ── Write #2: network_routers (topology/inventory table) ─────────────
            NetworkRouter router = new NetworkRouter();
            router.setName(assetCode);
            router.setIpAddress(request.getIpAddress());
            String targetVpnIp = (request.getVpnIp() != null && !request.getVpnIp().trim().isEmpty())
                    ? request.getVpnIp().trim()
                    : request.getIpAddress().trim();
            router.setVpnIp(targetVpnIp);
            router.setModel(hardwareInfo.getModel());
            router.setSerialNumber(hardwareInfo.getSerialNumber());
            router.setFirmwareVersion(hardwareInfo.getRouterosVersion());
            router.setStatus(true);
            router.setStationIdxno(station.getIdxno());
            router.setRouterUsername(request.getUsername());
            router.setRouterPassword(encryptedPassword);
            router.setApiPort(request.getPort() != null ? request.getPort() : 8728);
            router.setAuthenticationStatus("AUTHENTICATED");
            router.setDiscoveryStatus("PROVISIONED");
            router.setNodeStatus("ONLINE");
            router.setNotes(friendlyLabel);
            router.setLastDiscoveredAt(LocalDateTime.now());

            return networkRouterRepository.save(router);

        } catch (Exception e) {
            throw new ApiException("Failed to save and encrypt router profiles: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private RegionResponse mapToRegionResponse(Region region, boolean fetchTree) {
        return RegionResponse.builder()
                .idxno(region.getIdxno())
                .regionCode(region.getRegionCode())
                .name(region.getName())
                .description(region.getDescription())
                .isActive(region.getIsActive())
                .createdAt(region.getCreatedAt())
                .locations(fetchTree ? region.getLocations().stream()
                        .map(l -> mapToLocationResponse(l, true))
                        .collect(Collectors.toList()) : null)
                .build();
    }

    private LocationResponse mapToLocationResponse(Location location, boolean fetchTree) {
        return LocationResponse.builder()
                .idxno(location.getIdxno())
                .regionIdxno(location.getRegion().getIdxno())
                .regionName(location.getRegion().getName())
                .name(location.getName())
                .latitude(location.getLatitude())
                .longitude(location.getLongitude())
                .isActive(location.getIsActive())
                .createdAt(location.getCreatedAt())
                .stations(fetchTree ? location.getStations().stream()
                        .map(this::mapToStationResponse)
                        .collect(Collectors.toList()) : null)
                .build();
    }

    private StationResponse mapToStationResponse(Station station) {
        return StationResponse.builder()
                .idxno(station.getIdxno())
                .locationIdxno(station.getLocation().getIdxno())
                .locationName(station.getLocation().getName())
                .name(station.getName())
                .powerType(station.getPowerType())
                .backhaulType(station.getBackhaulType())
                .isActive(station.getIsActive())
                .createdAt(station.getCreatedAt())
                .build();
    }
}