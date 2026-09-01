package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.service.NetPackageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/hotspot")
@RequiredArgsConstructor
@Tag(name = "Hotspot Public", description = "Public captive portal endpoints for unauthenticated subscribers")
public class HotspotPublicController {

    private final NetPackageService netPackageService;

    @GetMapping("/packages")
    @Operation(summary = "Get active packages for public hotspot captive portal (No Auth Required)")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getPublicHotspotPackages() {
        List<NetPackageResponse> activePackages = netPackageService.getAllActive();
        return ResponseFactory.success("Active packages retrieved successfully", activePackages);
    }
}
