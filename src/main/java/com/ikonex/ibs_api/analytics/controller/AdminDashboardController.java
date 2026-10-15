package com.ikonex.ibs_api.analytics.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.analytics.service.AdminDashboardService;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RequiresPermission(menu = "MENU_10")
@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Dashboard", description = "Admin dashboard aggregates")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
public class AdminDashboardController {

    public static final String DASHBOARD_UNAVAILABLE = "DASHBOARD_UNAVAILABLE";

    private final AdminDashboardService adminDashboardService;

    @GetMapping("/admin")
    @Operation(summary = "Admin dashboard aggregates",
            description = "Auth: Bearer JWT, roles SYSADMIN, ADMIN, 01, 02. Query: companyId (optional; non-SYSADMIN "
                    + "callers are pinned to their own company and get 403 for another). Success: 200, data = "
                    + "AdminDashboardResponse. Data source failure: 503, message DASHBOARD_UNAVAILABLE, data = {requestId}. "
                    + "Nullability: see AdminDashboardResponse (null = unavailable, listed in unavailableMetrics).")
    public ResponseEntity<? extends ApiResponse<?>> getAdminDashboard(@RequestParam(required = false) String companyId) {
        try {
            return ResponseFactory.success("Admin dashboard loaded", adminDashboardService.getAdminDashboard(companyId));
        } catch (DataAccessException | org.springframework.transaction.CannotCreateTransactionException ex) {
            // CannotCreateTransactionException: the DB is down when the transaction opens. Other TransactionExceptions (commit-time validation, unexpected rollback) are not retryable 503s.
            String requestId = RequestIdFilter.currentRequestId();
            log.error("Admin dashboard unavailable requestId={}", requestId, ex);
            return ResponseFactory.error(HttpStatus.SERVICE_UNAVAILABLE, DASHBOARD_UNAVAILABLE,
                    Map.of("requestId", requestId));
        }
    }
}
