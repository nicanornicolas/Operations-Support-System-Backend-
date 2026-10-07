package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.service.RemoteAccessTunnelService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Track 1 — on-demand remote tunnels for {@code network_device} rows.
 *
 * Allocation keys on {@code network_device.id} (single source of truth). The
 * requester's "edge" public IP is captured (X-Forwarded-For first value, else
 * remote addr) and becomes the JIT lock for the WinBox relay accept loop.
 */
@RestController
@RequestMapping("/api/v1/network-devices")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
@RequiresPermission(menu = "NETWORK")
@RequiredArgsConstructor
@Tag(name = "Network Devices", description = "Manage Network devices")
public class RemoteAccessController {

    private final RemoteAccessTunnelService tunnelService;
    private final com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService deviceService;
    private final AuditLogService auditLogService;

    @Operation(summary = "Allocate a remote access tunnel for a device (WinBox relay + WebFig lease)",
            security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/{id}/tunnel/allocate")
    public ResponseEntity<ApiResponse<Map<String, Object>>> allocate(
            @PathVariable Long id,
            HttpServletRequest request) {
        // a tunnel reaches into the router: only for a router of the caller's company
        deviceService.findById(id);
        String clientIp = resolveClientIp(request);
        Map<String, Object> result = tunnelService.allocate(id, clientIp);
        result.put("authorizedIp", clientIp);
        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Allocate Remote Access Tunnel",
                AuditModules.Action.POST, "Allocated remote access tunnel for device ID: " + id
                        + " (port=" + result.get("port") + ")",
                "/api/v1/network-devices/" + id + "/tunnel/allocate", true);
        return ResponseFactory.success("Remote access tunnel allocated", result);
    }

    @Operation(summary = "Deallocate a remote access tunnel for a device",
            security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/{id}/tunnel/deallocate")
    public ResponseEntity<ApiResponse<Map<String, Object>>> deallocate(@PathVariable Long id) {
        deviceService.findById(id);
        Map<String, Object> result = tunnelService.deallocate(id);
        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Deallocate Remote Access Tunnel",
                AuditModules.Action.POST, "Deallocated remote access tunnel for device ID: " + id,
                "/api/v1/network-devices/" + id + "/tunnel/deallocate", true);
        return ResponseFactory.success("Remote access tunnel deallocated", result);
    }

    /** Set by the dashboard's server action, which is the only thing between the admin and this API. */
    static final String CLIENT_IP_HEADER = "X-Tunnel-Client-Ip";
    private static final java.util.regex.Pattern IP_LITERAL = java.util.regex.Pattern.compile("[0-9A-Fa-f:.]{3,45}");

    /**
     * The address the WinBox relay and the web console are locked to. The dashboard calls
     * this API from its own server, so the connection and X-Forwarded-For carry that
     * server's address; the admin's browser address arrives in {@value #CLIENT_IP_HEADER}.
     * The caller is an authenticated network admin choosing the lock for their own lease.
     */
    private String resolveClientIp(HttpServletRequest request) {
        String declared = request.getHeader(CLIENT_IP_HEADER);
        if (declared != null && IP_LITERAL.matcher(declared.trim()).matches()) {
            return declared.trim();
        }
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            return xForwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}