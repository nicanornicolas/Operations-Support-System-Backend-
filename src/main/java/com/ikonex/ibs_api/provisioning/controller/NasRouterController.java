package com.ikonex.ibs_api.provisioning.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.provisioning.dto.NasRouterListResponse;
import com.ikonex.ibs_api.provisioning.service.NasRouterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RequiresPermission(menu = "NETWORK_ROUTERS")
@RestController
@RequestMapping("/api/v1/provisioning")
@RequiredArgsConstructor
@Tag(name = "NAS Routers", description = "Provisioning router list endpoints")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class NasRouterController {

    private final NasRouterService nasRouterService;

    @GetMapping("/nas-routers")
    @Operation(summary = "List NAS routers with telemetry")
    @ApiResponse(responseCode = "200", description = "Unified NAS router list with telemetry",
            content = @Content(schema = @Schema(implementation = NasRouterListResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<NasRouterListResponse>> getNasRouters() {
        return ResponseFactory.success("NAS routers loaded", nasRouterService.listNasRouters());
    }
}
