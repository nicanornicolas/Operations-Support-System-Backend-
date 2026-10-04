package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.dto.AuditLogDTO;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/systemsetup/audit-logs")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
@RequiresPermission(menu = "SYSTEM_AUDIT")
public class AuditLogController {

    private final AuditLogService auditLogService;

    public AuditLogController(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @Operation(summary = "Get all audit logs", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping
    public ResponseEntity<ApiResponse<List<AuditLogDTO>>> getAllAuditLogs() {
        return ResponseFactory.success("Audit logs loaded successfully", auditLogService.getAllAuditLogs());
    }

    @Operation(summary = "Get the platform audit log (SYSADMIN): company switches and other events that belong to no company",
            security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/platform")
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<List<AuditLogDTO>>> getPlatformAuditLogs() {
        return ResponseFactory.success("Platform audit logs loaded successfully", auditLogService.getPlatformAuditLogs());
    }
}