package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.network.infrastructure.dto.*;
import java.util.List;

public interface InfrastructureService {
    RegionResponse createRegion(RegionRequest request);
    List<RegionResponse> getAllRegions(boolean tree);
    RegionResponse getRegionById(Long id);
    void deleteRegion(Long id);
    RegionResponse updateRegion(Long id, RegionUpdateRequest request);

    LocationResponse createLocation(LocationRequest request);
    List<LocationResponse> getLocationsByRegion(Long regionId);
    void deleteLocation(Long id);
    LocationResponse updateLocation(Long id, LocationUpdateRequest request);
    List<LocationResponse> getCompanyLocations();

    StationResponse createStation(StationRequest request);
    List<StationResponse> getStationsByLocation(Long locationId);
    void deleteStation(Long id);
    StationResponse updateStation(Long id, StationUpdateRequest request);
    List<StationResponse> getCompanyStations();

    RouterValidationResponse validateRouterConnectivity(RouterConnectionRequest request);
    com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter onboardRouter(RouterOnboardRequest request);
}