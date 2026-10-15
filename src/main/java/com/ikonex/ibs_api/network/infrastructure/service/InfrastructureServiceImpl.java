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
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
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
    private final CompanyAssignmentCascade companyAssignmentCascade;
    private final StationScopeGuard stationScopeGuard;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;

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
        String scope = currentCompanyScopeOrNull();
        if (tree) {
            return regionRepository.findAllActiveWithChildNodes().stream()
                    .map(r -> mapToRegionResponse(r, true, scope))
                    .collect(Collectors.toList());
        }
        return regionRepository.findAll().stream()
                .map(r -> mapToRegionResponse(r, false, scope))
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public RegionResponse getRegionById(Long id) {
        String scope = currentCompanyScopeOrNull();
        Region region = regionRepository.findById(id)
                .orElseThrow(() -> new ApiException("Region not found with ID: " + id, HttpStatus.NOT_FOUND));
        return mapToRegionResponse(region, true, scope);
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
    public RegionResponse updateRegion(Long id, RegionUpdateRequest request) {
        Region region = regionRepository.findById(id)
                .orElseThrow(() -> new ApiException("Region not found", HttpStatus.NOT_FOUND));
        region.setName(request.getName().trim());
        region.setDescription(request.getDescription());
        return mapToRegionResponse(regionRepository.save(region), false, currentCompanyScopeOrNull());
    }

    @Override
    public LocationResponse createLocation(LocationRequest request) {
        Region region = regionRepository.findById(request.getRegionIdxno())
                .orElseThrow(() -> new ApiException("Target Region not found with ID: " + request.getRegionIdxno(), HttpStatus.NOT_FOUND));

        Location location = Location.builder()
                // a location belongs to one company: the caller's, or the one a SYSADMIN has selected
                .companyId(companyAssignment.resolveForNewRecord(null))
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
        String scope = currentCompanyScopeOrNull();
        if (scope != null) {
            return locationRepository.findByRegionIdxnoAndCompanyId(regionId, scope).stream()
                    .map(l -> mapToLocationResponse(l, true, scope))
                    .collect(Collectors.toList());
        }
        return locationRepository.findByRegionIdxno(regionId).stream()
                .map(l -> mapToLocationResponse(l, true, null))
                .collect(Collectors.toList());
    }

    @Override
    public void deleteLocation(Long id) {
        Location location = stationScopeGuard.requireLocation(id, "Location not found");
        if (!location.getStations().isEmpty()) {
            throw new ApiException("Cannot delete location. It contains active stations.", HttpStatus.CONFLICT);
        }
        locationRepository.delete(location);
    }

    @Override
    public LocationResponse updateLocation(Long id, LocationUpdateRequest request) {
        Location location = stationScopeGuard.requireLocation(id, "Location not found");
        location.setName(request.getName().trim());
        location.setLatitude(request.getLatitude());
        location.setLongitude(request.getLongitude());
        return mapToLocationResponse(locationRepository.save(location), false, location.getCompanyId());
    }

    /** Every location of the caller's company, or of every company for a SYSADMIN on "all companies". */
    @Override
    @Transactional(readOnly = true)
    public List<LocationResponse> getCompanyLocations() {
        String scope = currentCompanyScopeOrNull();
        List<Location> locations = scope != null ? locationRepository.findByCompanyId(scope) : locationRepository.findAll();
        return locations.stream()
                .sorted(java.util.Comparator.comparing(Location::getName, String.CASE_INSENSITIVE_ORDER))
                .map(l -> mapToLocationResponse(l, false, scope))
                .collect(Collectors.toList());
    }

    @Override
    public StationResponse createStation(StationRequest request) {
        // a station can only be added under a location of the caller's company
        Location location = stationScopeGuard.requireLocation(request.getLocationIdxno(),
                "Target Location not found with ID: " + request.getLocationIdxno());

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
        String scope = currentCompanyScopeOrNull();
        if (scope != null) {
            Location location = locationRepository.findById(locationId).orElse(null);
            if (location == null || location.getCompanyId() == null
                    || !location.getCompanyId().equalsIgnoreCase(scope)) {
                return List.of();
            }
        }
        return stationRepository.findByLocationIdxno(locationId).stream()
                .map(this::mapToStationResponse)
                .collect(Collectors.toList());
    }

    @Override
    public StationResponse updateStation(Long id, StationUpdateRequest request) {
        Station station = stationScopeGuard.requireStation(id);
        station.setName(request.getName().trim());
        if (request.getPowerType() != null && !request.getPowerType().isBlank()) {
            station.setPowerType(request.getPowerType().trim().toUpperCase());
        }
        if (request.getBackhaulType() != null && !request.getBackhaulType().isBlank()) {
            station.setBackhaulType(request.getBackhaulType().trim().toUpperCase());
        }
        return mapToStationResponse(stationRepository.save(station));
    }

    /** Every station of the caller's company, or of every company for a SYSADMIN on "all companies". */
    @Override
    @Transactional(readOnly = true)
    public List<StationResponse> getCompanyStations() {
        String scope = currentCompanyScopeOrNull();
        List<Station> stations = scope != null ? stationRepository.findByLocation_CompanyId(scope) : stationRepository.findAll();
        return stations.stream()
                .sorted(java.util.Comparator.comparing(Station::getName, String.CASE_INSENSITIVE_ORDER))
                .map(this::mapToStationResponse)
                .collect(Collectors.toList());
    }

    @Override
    public void deleteStation(Long id) {
        Station station = stationScopeGuard.requireStation(id);
        stationRepository.delete(station);
    }

    @Override
    public RouterValidationResponse validateRouterConnectivity(RouterConnectionRequest request) {
        // a router linked by zero-touch provisioning already has its records and credentials: taking
        // it through manual onboarding would rename it and add a second router record for one address
        if (request.getIpAddress() != null && networkDeviceRepository.findByIpAddress(request.getIpAddress().trim())
                .filter(com.ikonex.ibs_api.networkdevice.service.RouterProvisioningService::isZtpManaged).isPresent()) {
            throw new ApiException("This router was linked by zero-touch provisioning and is already registered. "
                    + "Change it from Network > Routers; to re-run provisioning use Link MikroTik (ZTP) with the same name.",
                    HttpStatus.CONFLICT);
        }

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

        String effectiveCompany = companyAssignmentCascade.resolve(request.getCompanyCode(), station.getIdxno());

        RouterConnectionRequest testConn = RouterConnectionRequest.builder()
                .ipAddress(request.getIpAddress())
                .port(request.getPort())
                .username(request.getUsername())
                .password(request.getPassword())
                .build();

        RouterValidationResponse hardwareInfo = validateRouterConnectivity(testConn);

        try {
            String encryptedPassword = aesEncryptionUtil.encrypt(request.getPassword());

            String locationName = station.getLocation() != null && station.getLocation().getName() != null
                    ? station.getLocation().getName().trim()
                    : station.getName();

            // ── Standardized asset naming (RTR-<CMP>[-<SUBLOC>]-<LETTER>) ───────
            String assetCode = routerNamingService.generateAssetCode(
                    request.getRouterName(), effectiveCompany, locationName,
                    networkRouterRepository.findAll());
            String suffixLetter = assetCode.substring(assetCode.length() - 1);
            String friendlyLabel = routerNamingService.friendlyLabel(
                    request.getRouterName(), effectiveCompany, locationName, suffixLetter);
            String roleLabel = mapRouterRole(request.getRouterRole());

            // ── Write `#1`: network_device (authoritative monitoring/SNMP table) ──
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
            device.setCompanyId(effectiveCompany);
            device.setRouterRole(roleLabel);
            device.setSubLocation(locationName);
            device.setSuffixLetter(suffixLetter);
            device.setLastCheckedAt(LocalDateTime.now());
            device.setLastSeenAt(LocalDateTime.now());
            networkDeviceRepository.save(device);

            // ── Write `#2`: network_routers (topology/inventory table) ─────────────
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
            router.setCompanyId(effectiveCompany);
            router.setRouterRole(roleLabel);
            router.setSubLocation(locationName);
            router.setSuffixLetter(suffixLetter);
            if (request.getPppoeEnabled() != null) router.setPppoeEnabled(request.getPppoeEnabled());
            if (request.getHotspotEnabled() != null) router.setHotspotEnabled(request.getHotspotEnabled());
            router.setLastDiscoveredAt(LocalDateTime.now());

            return networkRouterRepository.save(router);

        } catch (Exception e) {
            throw new ApiException("Failed to save and encrypt router profiles: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private RegionResponse mapToRegionResponse(Region region, boolean fetchTree) {
        return mapToRegionResponse(region, fetchTree, null);
    }

    private RegionResponse mapToRegionResponse(Region region, boolean fetchTree, String scope) {
        List<LocationResponse> locations = null;
        if (fetchTree && region.getLocations() != null) {
            locations = region.getLocations().stream()
                    .filter(l -> scope == null || (l.getCompanyId() != null
                            && l.getCompanyId().equalsIgnoreCase(scope)))
                    .map(l -> mapToLocationResponse(l, true, scope))
                    .collect(Collectors.toList());
        }
        return RegionResponse.builder()
                .idxno(region.getIdxno())
                .regionCode(region.getRegionCode())
                .name(region.getName())
                .description(region.getDescription())
                .isActive(region.getIsActive())
                .createdAt(region.getCreatedAt())
                .locations(locations)
                .build();
    }

    private LocationResponse mapToLocationResponse(Location location, boolean fetchStations) {
        return mapToLocationResponse(location, fetchStations, null);
    }

    private LocationResponse mapToLocationResponse(Location location, boolean fetchStations, String scope) {
        List<StationResponse> stations = null;
        if (fetchStations && location.getStations() != null) {
            stations = location.getStations().stream()
                    .filter(s -> scope == null || (location.getCompanyId() != null
                            && location.getCompanyId().equalsIgnoreCase(scope)))
                    .map(this::mapToStationResponse)
                    .collect(Collectors.toList());
        }
        return LocationResponse.builder()
                .idxno(location.getIdxno())
                .regionIdxno(location.getRegion().getIdxno())
                .regionName(location.getRegion().getName())
                .name(location.getName())
                .companyId(location.getCompanyId())
                .latitude(location.getLatitude())
                .longitude(location.getLongitude())
                .isActive(location.getIsActive())
                .createdAt(location.getCreatedAt())
                .stations(stations)
                .build();
    }

    private StationResponse mapToStationResponse(Station station) {
        String companyId = station.getLocation() != null ? station.getLocation().getCompanyId() : null;
        return StationResponse.builder()
                .idxno(station.getIdxno())
                .locationIdxno(station.getLocation().getIdxno())
                .locationName(station.getLocation().getName())
                .companyId(companyId)
                .name(station.getName())
                .powerType(station.getPowerType())
                .backhaulType(station.getBackhaulType())
                .isActive(station.getIsActive())
                .createdAt(station.getCreatedAt())
                .build();
    }

    /**
     * Company scope for non-platform users. Platform admins get the company selected
     * in the dashboard switcher, or null (see everything) while "All companies" is selected.
     */
    private String currentCompanyScopeOrNull() {
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        if (principal == null) {
            return null;
        }
        if (CompanyAssignmentCascade.isPlatformAdmin(principal)) {
            return com.ikonex.ibs_api.security.context.TenantContext.getCompanyCode();
        }
        return principal.getCompanyScope();
    }

    /** Map the wizard role enum to a clean operational label for router_role. */
    private String mapRouterRole(String routerRole) {
        if (routerRole == null || routerRole.isBlank()) return "Hotspot POP";
        return switch (routerRole.trim().toUpperCase()) {
            case "CORE" -> "Core Gateway";
            case "DISTRIBUTION" -> "Distribution Node";
            case "PPPOE" -> "Residential PPPoE Node";
            case "HOTSPOT" -> "Hotspot POP";
            default -> routerRole.trim();
        };
    }
}