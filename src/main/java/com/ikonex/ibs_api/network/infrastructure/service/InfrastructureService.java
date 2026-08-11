package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.network.infrastructure.dto.*;
import java.util.List;

public interface InfrastructureService {
    RegionResponse createRegion(RegionRequest request);
    List<RegionResponse> getAllRegions(boolean tree);
    RegionResponse getRegionById(Long id);
    void deleteRegion(Long id);

    LocationResponse createLocation(LocationRequest request);
    List<LocationResponse> getLocationsByRegion(Long regionId);
    void deleteLocation(Long id);

    StationResponse createStation(StationRequest request);
    List<StationResponse> getStationsByLocation(Long locationId);
    void deleteStation(Long id);

    RouterValidationResponse validateRouterConnectivity(RouterConnectionRequest request);
    com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter onboardRouter(RouterOnboardRequest request);
}