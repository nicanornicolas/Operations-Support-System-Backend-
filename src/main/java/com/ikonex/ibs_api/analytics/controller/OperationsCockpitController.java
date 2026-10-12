package com.ikonex.ibs_api.analytics.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.analytics.dto.OperationsCockpitResponse;
import com.ikonex.ibs_api.analytics.service.OperationsCockpitService;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RequiresPermission(menu = "DASHBOARD_MANAGEMENT")
@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
@Tag(name = "Dashboard", description = "Live operations cockpit")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class OperationsCockpitController {

    private final OperationsCockpitService operationsCockpitService;

    @GetMapping("/operations-cockpit")
    @Operation(summary = "Get live operations cockpit data", description = "Returns aggregated dashboard metrics for the resolved company scope")
    public ResponseEntity<ApiResponse<OperationsCockpitResponse>> getOperationsCockpit(
            @RequestParam(required = false) String companyId) {
        OperationsCockpitResponse response = operationsCockpitService.getOperationsCockpit(companyId);
        return ResponseFactory.success("Operations cockpit loaded", response);
    }
}
