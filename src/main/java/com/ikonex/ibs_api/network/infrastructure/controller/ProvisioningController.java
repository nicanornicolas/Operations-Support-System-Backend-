package com.ikonex.ibs_api.network.infrastructure.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.infrastructure.dto.RouterCapacityResponse;
import com.ikonex.ibs_api.network.infrastructure.service.CapacityService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/network/provisioning")
@RequiredArgsConstructor
public class ProvisioningController {

    private final CapacityService capacityService;
    private final com.ikonex.ibs_api.network.infrastructure.service.StationScopeGuard stationScopeGuard;

    @GetMapping("/station/{stationId}/load")
    @RequiresPermission(menu = "NETWORK")
    public ResponseEntity<ApiResponse<List<RouterCapacityResponse>>> getStationLoadIndex(@PathVariable Long stationId) {
        stationScopeGuard.requireStation(stationId);
        List<RouterCapacityResponse> response = capacityService.getCapacityMetricsByStation(stationId);
        return ResponseFactory.success("Station load parameters calculated successfully", response);
    }
}
