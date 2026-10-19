package com.ikonex.ibs_api.systemsetup.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.dto.AuditLogDTO;
import com.ikonex.ibs_api.systemsetup.service.AuditLogPageService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogPageService.AuditLogPage;
import com.ikonex.ibs_api.systemsetup.service.AuditLogPageService.Filter;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1/systemsetup/audit-logs")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
@RequiresPermission(menu = "SYSTEM_AUDIT")
public class AuditLogController {

    private final AuditLogService auditLogService;
    private final AuditLogPageService pages;

    public AuditLogController(AuditLogService auditLogService,
                              AuditLogPageService pages) {
        this.auditLogService = auditLogService;
        this.pages = pages;
    }

    @Operation(summary = "One page of the audit log, newest first, filtered in the database",
            description = "search: part of the user, module, description or path. from/to: dates (yyyy-MM-dd), inclusive. "
                    + "size: up to 200. Also returns the modules and actions present, for filter lists.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/page")
    public ResponseEntity<ApiResponse<AuditLogPage>> page(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String action,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseFactory.success("Audit logs loaded successfully", pages.companyLog(
                new Filter(search, module, action, from, to), page, size));
    }

    @Operation(summary = "One page of the platform audit log (SYSADMIN), newest first, filtered in the database",
            security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/platform/page")
    @PreAuthorize("hasRole('SYSADMIN')")
    public ResponseEntity<ApiResponse<AuditLogPage>> platformPage(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String action,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseFactory.success("Platform audit logs loaded successfully", pages.platformLog(
                new Filter(search, module, action, from, to), page, size));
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