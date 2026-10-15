package com.ikonex.ibs_api.analytics.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.analytics.dto.AnalyticsDashboardResponse;
import com.ikonex.ibs_api.analytics.report.AnalyticsQuery;
import com.ikonex.ibs_api.analytics.report.AnalyticsQueryResolver;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportService;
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

@RequiresPermission(menu = "nav-analytics")
@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
@Tag(name = "Unified Analytics", description = "Unified dashboard analytics endpoint")
@SecurityRequirement(name = "bearerAuth")
// finance (03) reads analytics, nothing more (owner decision 2026-10-12); writes are narrowed per action
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class UnifiedAnalyticsController {

    private final UnifiedAnalyticsService unifiedAnalyticsService;
    private final AnalyticsQueryResolver queryResolver;
    private final AnalyticsReportService reportService;

    @GetMapping("/unified")
    @Operation(summary = "Get unified analytics dashboard data",
            description = "Auth: Bearer JWT, roles SYSADMIN, ADMIN, 01, 02. companyId is optional; non-SYSADMIN "
                    + "callers are pinned to their own company (403 for another).\n\n"
                    + "report: the eight KPIs and the payments trend for period (DAILY, WEEKLY, MONTHLY default, "
                    + "YEARLY, LAST_YEAR) or from/to (YYYY-MM-DD, at most 366 days, not after today), one routerId, "
                    + "service (ALL, HOTSPOT, PPPOE; payments trend only) and interval (DAY, WEEK, MONTH). An invalid "
                    + "filter is a 400 naming the parameter. The resolved filters are in report.context.\n\n"
                    + "Every other field keeps its meaning: the last 30 Nairobi days including today, compared with "
                    + "the 30 days before, whatever filters are sent. legacy=false leaves them null and skips "
                    + "their queries.\n\n"
                    + "Money: decimal strings. Data source failure: 503 DATA_SOURCE_UNAVAILABLE with data.requestId.")
    @ApiResponse(responseCode = "200", description = "Unified analytics dashboard data",
            content = @Content(schema = @Schema(implementation = AnalyticsDashboardResponse.class)))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<AnalyticsDashboardResponse>> getUnifiedAnalytics(
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String period,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String routerId,
            @RequestParam(required = false) String service,
            @RequestParam(required = false) String interval,
            @RequestParam(defaultValue = "true") boolean legacy) {
        // filters are checked first: a bad one is a 400 before any figure is read
        AnalyticsQuery query = queryResolver.resolve(
                new AnalyticsQueryResolver.Params(companyId, period, from, to, routerId, service, interval));
        AnalyticsDashboardResponse response = legacy
                ? unifiedAnalyticsService.getDashboard(companyId)
                : new AnalyticsDashboardResponse();
        response.setReport(reportService.summary(query));
        return ResponseFactory.success("Unified analytics dashboard loaded", response);
    }
}
