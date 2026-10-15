package com.ikonex.ibs_api.network.infrastructure.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.infrastructure.dto.LocationRequest;
import com.ikonex.ibs_api.network.infrastructure.dto.LocationResponse;
import com.ikonex.ibs_api.network.infrastructure.service.InfrastructureService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/network/locations")
@RequiredArgsConstructor
@RequiresPermission(menu = "NETWORK")
public class LocationController {

    private final InfrastructureService infrastructureService;

    @PostMapping
    public ResponseEntity<ApiResponse<LocationResponse>> createLocation(@Valid @RequestBody LocationRequest request) {
        LocationResponse response = infrastructureService.createLocation(request);
        return ResponseFactory.success("Location created successfully", response);
    }

    @GetMapping("/region/{regionId}")
    public ResponseEntity<ApiResponse<List<LocationResponse>>> getLocationsByRegion(@PathVariable Long regionId) {
        List<LocationResponse> response = infrastructureService.getLocationsByRegion(regionId);
        return ResponseFactory.success("Locations retrieved successfully", response);
    }

    /** Every location of the company (a SYSADMIN on "all companies" sees every company's). */
    @GetMapping
    public ResponseEntity<ApiResponse<List<LocationResponse>>> getCompanyLocations() {
        return ResponseFactory.success("Locations retrieved successfully", infrastructureService.getCompanyLocations());
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<LocationResponse>> updateLocation(@PathVariable Long id,
            @Valid @RequestBody com.ikonex.ibs_api.network.infrastructure.dto.LocationUpdateRequest request) {
        return ResponseFactory.success("Location updated successfully", infrastructureService.updateLocation(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteLocation(@PathVariable Long id) {
        infrastructureService.deleteLocation(id);
        return ResponseFactory.success("Location deleted successfully", null);
    }
}