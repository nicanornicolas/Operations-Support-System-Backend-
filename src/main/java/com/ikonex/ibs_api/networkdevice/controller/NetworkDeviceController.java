package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.service.HotspotService;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

// ═══════════════════════════════════════════════════════════════════════════
// DEVICE CONTROLLER
// ═══════════════════════════════════════════════════════════════════════════

@RestController
@RequestMapping("/api/v1/network-devices")
@RequiredArgsConstructor
@Tag(name = "Network Devices", description = "Manage Network devices")
public class NetworkDeviceController {

    private final NetworkDeviceService deviceService;
    private final AuditLogService auditLogService;

    @Operation(summary = "Add a new Network device", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping
    public ResponseEntity<ApiResponse<DeviceResponse>> addDevice(
            @RequestBody AddDeviceRequest request) {

        DeviceResponse response = deviceService.addDevice(request);

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "Add MikroTik Device",
                AuditModules.Action.POST,
                "Added MikroTik device: " + request.getName() + " (" + request.getIpAddress() + ")",
                "/api/v1/network-devices",
                true
        );

        return ResponseFactory.created("Device added successfully", response);
    }

    @Operation(summary = "Get all MikroTik devices", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping
    public ResponseEntity<ApiResponse<List<DeviceResponse>>> getAllDevices() {

        List<DeviceResponse> devices = deviceService.getAllDevices();

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "View MikroTik Devices",
                AuditModules.Action.GET,
                "Fetched all network devices (" + devices.size() + " records)",
                "/api/v1/network-devices",
                true
        );

        return ResponseFactory.success("Devices loaded successfully", devices);
    }

    @Operation(summary = "Get live status of a MikroTik device", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{id}/status")
    public ResponseEntity<ApiResponse<DeviceStatusResponse>> getDeviceStatus(
            @PathVariable Long id) {

        DeviceStatusResponse status = deviceService.getDeviceStatus(id);

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "View Device Status",
                AuditModules.Action.GET,
                "Fetched live status for device ID: " + id + " — online: " + status.isOnline(),
                "/api/v1/network-devices/" + id + "/status",
                true
        );

        return ResponseFactory.success("Device status loaded", status);
    }

    @Operation(summary = "Get interfaces and connected neighbors for a device", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{id}/interfaces")
    public ResponseEntity<ApiResponse<List<Map<String, String>>>> getInterfaces(
            @PathVariable Long id) {

        List<Map<String, String>> interfaces = deviceService.getDeviceInterfaces(id);

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "View Device Interfaces",
                AuditModules.Action.GET,
                "Fetched interfaces for device ID: " + id,
                "/api/v1/network-devices/" + id + "/interfaces",
                true
        );

        return ResponseFactory.success("Interfaces loaded successfully", interfaces);
    }
}

