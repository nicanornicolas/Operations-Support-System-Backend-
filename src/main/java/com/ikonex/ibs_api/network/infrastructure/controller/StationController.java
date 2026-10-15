package com.ikonex.ibs_api.network.infrastructure.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.infrastructure.dto.StationRequest;
import com.ikonex.ibs_api.network.infrastructure.dto.StationResponse;
import com.ikonex.ibs_api.network.infrastructure.service.InfrastructureService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/network/stations")
@RequiredArgsConstructor
@RequiresPermission(menu = "NETWORK")
public class StationController {

    private final InfrastructureService infrastructureService;

    @PostMapping
    public ResponseEntity<ApiResponse<StationResponse>> createStation(@Valid @RequestBody StationRequest request) {
        StationResponse response = infrastructureService.createStation(request);
        return ResponseFactory.success("Station created successfully", response);
    }

    @GetMapping("/location/{locationId}")
    public ResponseEntity<ApiResponse<List<StationResponse>>> getStationsByLocation(@PathVariable Long locationId) {
        List<StationResponse> response = infrastructureService.getStationsByLocation(locationId);
        return ResponseFactory.success("Stations retrieved successfully", response);
    }

    /** Every station of the company (a SYSADMIN on "all companies" sees every company's). */
    @GetMapping
    public ResponseEntity<ApiResponse<List<StationResponse>>> getCompanyStations() {
        return ResponseFactory.success("Stations retrieved successfully", infrastructureService.getCompanyStations());
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<StationResponse>> updateStation(@PathVariable Long id,
            @Valid @RequestBody com.ikonex.ibs_api.network.infrastructure.dto.StationUpdateRequest request) {
        return ResponseFactory.success("Station updated successfully", infrastructureService.updateStation(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteStation(@PathVariable Long id) {
        infrastructureService.deleteStation(id);
        return ResponseFactory.success("Station deleted successfully", null);
    }
}