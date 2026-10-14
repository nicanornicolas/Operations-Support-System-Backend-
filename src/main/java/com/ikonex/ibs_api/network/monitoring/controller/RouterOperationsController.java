package com.ikonex.ibs_api.network.monitoring.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.monitoring.service.RouterInspectionService;
import com.ikonex.ibs_api.network.monitoring.service.RouterOverviewService;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.stepup.RequireStepUp;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * The router operations page: figures, payments, and what the page reads or changes on the
 * router itself. Every call checks the router is in the caller's company scope; reading the
 * router's password and RADIUS secret is SYSADMIN only, behind step-up, and audited.
 */
@RestController
@RequestMapping("/api/v1/network/routers/{routerId}")
@RequiredArgsConstructor
@RequiresPermission(menu = "NETWORK_ROUTERS")
public class RouterOperationsController {

    private final RouterScopeGuard routerScopeGuard;
    private final RouterOverviewService overviewService;
    private final RouterInspectionService inspectionService;
    private final AuditLogService auditLogService;

    @Operation(summary = "Router figures: users, data and revenue this month, uptime, health score")
    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<Map<String, Object>>> overview(@PathVariable Long routerId) {
        return ResponseFactory.success("Router overview", overviewService.overview(routerScopeGuard.require(routerId)));
    }

    @Operation(summary = "Revenue postings attributed to this router, newest first (up to 100)")
    @GetMapping("/payments")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> payments(
            @PathVariable Long routerId, @RequestParam(defaultValue = "30") int days) {
        return ResponseFactory.success("Router payments", overviewService.payments(routerScopeGuard.require(routerId), days));
    }

    @Operation(summary = "The router's own log, newest first")
    @GetMapping("/logs")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> logs(@PathVariable Long routerId) {
        return ResponseFactory.success("Router log", inspectionService.logs(routerScopeGuard.require(routerId)));
    }

    @Operation(summary = "Scheduled jobs on the router; the script text is shown to SYSADMIN only")
    @GetMapping("/scheduler")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> scheduler(@PathVariable Long routerId) {
        return ResponseFactory.success("Router scheduler",
                inspectionService.scheduler(routerScopeGuard.require(routerId), isSysadmin()));
    }

    @Operation(summary = "Scripts on the router; the script text is shown to SYSADMIN only")
    @GetMapping("/scripts")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> scripts(@PathVariable Long routerId) {
        return ResponseFactory.success("Router scripts",
                inspectionService.scripts(routerScopeGuard.require(routerId), isSysadmin()));
    }

    @Operation(summary = "Backup files stored on the router")
    @GetMapping("/backups")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> backups(@PathVariable Long routerId) {
        return ResponseFactory.success("Router backups", inspectionService.backups(routerScopeGuard.require(routerId)));
    }

    @Operation(summary = "Save a backup on the router")
    @PostMapping("/backups")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createBackup(@PathVariable Long routerId) {
        NetworkRouter router = routerScopeGuard.require(routerId);
        Map<String, Object> result = inspectionService.createBackup(router);
        audit("Router Backup", "POST", "Saved backup " + result.get("name") + " on router " + router.getName(),
                routerId, "/backups");
        return ResponseFactory.success("Backup saved on the router", result);
    }

    @Operation(summary = "IP services on the router: port, allowed addresses, on/off")
    @GetMapping("/services")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> services(@PathVariable Long routerId) {
        return ResponseFactory.success("Router services", inspectionService.services(routerScopeGuard.require(routerId)));
    }

    @Operation(summary = "Turn the router's WinBox service on or off")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @PutMapping("/services/winbox")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> setWinbox(
            @PathVariable Long routerId, @RequestBody Map<String, Boolean> body) {
        NetworkRouter router = routerScopeGuard.require(routerId);
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        List<Map<String, Object>> services = inspectionService.setWinbox(router, enabled);
        audit("Router WinBox", "PUT", (enabled ? "Enabled" : "Disabled") + " WinBox on router " + router.getName(),
                routerId, "/services/winbox");
        return ResponseFactory.success("WinBox " + (enabled ? "enabled" : "disabled"), services);
    }

    @Operation(summary = "Hotspot servers, user timeouts and whether the router serves our current login page")
    @GetMapping("/hotspot")
    public ResponseEntity<ApiResponse<Map<String, Object>>> hotspot(@PathVariable Long routerId) {
        return ResponseFactory.success("Router hotspot settings", inspectionService.hotspot(routerScopeGuard.require(routerId)));
    }

    @Operation(summary = "Set idle and keepalive timeouts of the default hotspot user profile")
    @PutMapping("/hotspot")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateHotspot(
            @PathVariable Long routerId, @RequestBody Map<String, String> body) {
        NetworkRouter router = routerScopeGuard.require(routerId);
        Map<String, Object> result = inspectionService.updateHotspotTimeouts(router,
                body.get("idleTimeout"), body.get("keepaliveTimeout"));
        audit("Router Hotspot Timeouts", "PUT", "Set hotspot idle-timeout=" + body.get("idleTimeout")
                + " keepalive-timeout=" + body.get("keepaliveTimeout") + " on router " + router.getName(),
                routerId, "/hotspot");
        return ResponseFactory.success("Hotspot timeouts updated", result);
    }

    @Operation(summary = "Connection details without secrets: API login name and port, RADIUS server, remote access")
    @GetMapping("/connection")
    public ResponseEntity<ApiResponse<Map<String, Object>>> connection(@PathVariable Long routerId) {
        Map<String, Object> result = new java.util.LinkedHashMap<>(
                inspectionService.connection(routerScopeGuard.require(routerId)));
        result.put("canRevealSecrets", isSysadmin());
        return ResponseFactory.success("Router connection", result);
    }

    @Operation(summary = "Reveal the router's API password and RADIUS secret (SYSADMIN, step-up, audited)")
    @PostMapping("/secrets/reveal")
    @PreAuthorize("hasRole('SYSADMIN')")
    @RequireStepUp
    public ResponseEntity<ApiResponse<Map<String, Object>>> revealSecrets(@PathVariable Long routerId) {
        NetworkRouter router = routerScopeGuard.require(routerId);
        Map<String, Object> secrets = inspectionService.secrets(router);
        audit("Router Secrets Revealed", "POST", "Revealed the API password and RADIUS secret of router "
                + router.getName(), routerId, "/secrets/reveal");
        return ResponseFactory.success("Router secrets", secrets);
    }

    private static boolean isSysadmin() {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        return user != null && SecurityUtils.ROLE_SYSADMIN.equals(user.getRole());
    }

    private void audit(String subModule, String action, String description, Long routerId, String path) {
        auditLogService.log(SecurityUtils.getCurrentUsername(), AuditModules.SYSTEM_SETUP, subModule, action,
                description, "/api/v1/network/routers/" + routerId + path, true);
    }
}
