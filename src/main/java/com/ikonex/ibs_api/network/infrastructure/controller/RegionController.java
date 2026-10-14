package com.ikonex.ibs_api.network.infrastructure.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.infrastructure.dto.RegionRequest;
import com.ikonex.ibs_api.network.infrastructure.dto.RegionResponse;
import com.ikonex.ibs_api.network.infrastructure.service.InfrastructureService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Regions are shared by every company")
@RestController
@RequestMapping("/api/v1/network/regions")
@RequiredArgsConstructor
@RequiresPermission(menu = "NETWORK")
public class RegionController {

    private final InfrastructureService infrastructureService;

    @PostMapping
    public ResponseEntity<ApiResponse<RegionResponse>> createRegion(@Valid @RequestBody RegionRequest request) {
        RegionResponse response = infrastructureService.createRegion(request);
        return ResponseFactory.success("Region created successfully", response);
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<RegionResponse>>> getAllRegions(
            @RequestParam(value = "tree", defaultValue = "false") boolean tree) {
        List<RegionResponse> response = infrastructureService.getAllRegions(tree);
        return ResponseFactory.success("Regions retrieved successfully", response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<RegionResponse>> getRegionById(@PathVariable Long id) {
        RegionResponse response = infrastructureService.getRegionById(id);
        return ResponseFactory.success("Region retrieved successfully", response);
    }

    /** Regions are shared by every company, so only the platform renames one. */
    @PutMapping("/{id}")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<RegionResponse>> updateRegion(@PathVariable Long id,
            @Valid @RequestBody com.ikonex.ibs_api.network.infrastructure.dto.RegionUpdateRequest request) {
        return ResponseFactory.success("Region updated successfully", infrastructureService.updateRegion(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteRegion(@PathVariable Long id) {
        infrastructureService.deleteRegion(id);
        return ResponseFactory.success("Region deleted successfully", null);
    }
}