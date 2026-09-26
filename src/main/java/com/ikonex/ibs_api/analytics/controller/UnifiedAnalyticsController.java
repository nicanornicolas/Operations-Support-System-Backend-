package com.ikonex.ibs_api.analytics.controller;

import com.ikonex.ibs_api.analytics.dto.AnalyticsDashboardResponse;
import com.ikonex.ibs_api.analytics.service.UnifiedAnalyticsService;
import com.ikonex.ibs_api.common.response.ResponseFactory;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
@Tag(name = "Unified Analytics", description = "Unified dashboard analytics endpoint")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
public class UnifiedAnalyticsController {

    private final UnifiedAnalyticsService unifiedAnalyticsService;

    @GetMapping("/unified")
    @Operation(summary = "Get unified analytics dashboard data",
            description = "Auth: Bearer JWT, roles SYSADMIN, ADMIN, 01, 02. Query: companyId (optional; non-SYSADMIN "
                    + "callers are pinned to their own company, 403 for another). Window: last 30 Nairobi days including "
                    + "today, compared with the 30 days before. Money: decimal strings, KES. Data source failure: 503 "
                    + "DATA_SOURCE_UNAVAILABLE with data.requestId.")
    @ApiResponse(responseCode = "200", description = "Unified analytics dashboard data",
            content = @Content(schema = @Schema(implementation = AnalyticsDashboardResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<AnalyticsDashboardResponse>> getUnifiedAnalytics(
            @RequestParam(required = false) String companyId) {
        return ResponseFactory.success("Unified analytics dashboard loaded", unifiedAnalyticsService.getDashboard(companyId));
    }
}
