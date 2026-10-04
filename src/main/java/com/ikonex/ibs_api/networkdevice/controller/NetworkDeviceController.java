package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.*;
import com.ikonex.ibs_api.networkdevice.service.NetworkDeviceService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.stepup.RequireStepUp;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;



@RestController
@RequestMapping("/api/v1/network-devices")
@RequiredArgsConstructor
@RequiresPermission(menu = "NETWORK")
@Tag(name = "Network Devices", description = "Manage Network devices")
public class NetworkDeviceController {

    private final NetworkDeviceService deviceService;
    private final AuditLogService auditLogService;

    @Operation(summary = "Add a new Network device", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping
    public ResponseEntity<ApiResponse<DeviceResponse>> addDevice(@RequestBody AddDeviceRequest request) 
    {
        DeviceResponse response = deviceService.addDevice(request);

        auditLogService.log("anonymous",AuditModules.SYSTEM_SETUP,"Add MikroTik Device",AuditModules.Action.POST,
          "Added MikroTik device: " + request.getName() + " (" + request.getIpAddress() + ")","/api/v1/network-devices",true);
        return ResponseFactory.created("Device added successfully", response);
    }

    @Operation(summary = "Bulk import network devices from JSON", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/bulk-import")
    public ResponseEntity<ApiResponse<List<DeviceResponse>>> bulkImport(@RequestBody List<AddDeviceRequest> requests) {
        List<DeviceResponse> response = deviceService.bulkImportJson(requests);
        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Bulk Import Devices", AuditModules.Action.POST,
                "Imported network devices: " + response.size(), "/api/v1/network-devices/bulk-import", true);
        return ResponseFactory.created("Devices imported successfully", response);
    }

    @Operation(summary = "Bulk import network devices from CSV", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping(value = "/bulk-import/csv", consumes = {"text/csv", "text/plain"})
    public ResponseEntity<ApiResponse<List<DeviceResponse>>> bulkImportCsv(@RequestBody String csv) {
        List<DeviceResponse> response = deviceService.bulkImportCsv(csv);
        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Bulk Import Devices CSV", AuditModules.Action.POST,
                "Imported network devices from CSV: " + response.size(), "/api/v1/network-devices/bulk-import/csv", true);
        return ResponseFactory.created("Devices imported successfully", response);
    }

    @Operation(summary = "Get all MikroTik devices", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping
    public ResponseEntity<ApiResponse<List<DeviceResponse>>> getAllDevices() {

        List<DeviceResponse> devices = deviceService.getAllDevices();

        auditLogService.log("anonymous",AuditModules.SYSTEM_SETUP,"View MikroTik Devices",AuditModules.Action.GET,
                "Fetched all network devices (" + devices.size() + " records)","/api/v1/network-devices",true);
        return ResponseFactory.success("Devices loaded successfully", devices);
    }

    @Operation(summary = "Get device health dashboard data", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/health-summary")
    public ResponseEntity<ApiResponse<DeviceHealthSummary>> getHealthSummary() {
        return ResponseFactory.success("Device health summary loaded", deviceService.getHealthSummary());
    }

    @Operation(summary = "Get device activity timeline", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{id}/activity")
    public ResponseEntity<ApiResponse<List<DeviceActivityItem>>> getDeviceActivity(@PathVariable Long id) {
        return ResponseFactory.success("Device activity loaded", deviceService.getDeviceActivityTimeline(id));
    }

    @Operation(
    	    summary = "Get cached status of a MikroTik device",
    	    security = @SecurityRequirement(name = "bearerAuth")
    	)
    	@GetMapping("/{id}/status")
    	public ResponseEntity<ApiResponse<DeviceStatusResponse>> getDeviceStatus(
    	        @PathVariable Long id)
    	{
    	    DeviceStatusResponse status = deviceService.getDeviceStatus(id);

    	    auditLogService.log(
    	            "anonymous",
    	            AuditModules.SYSTEM_SETUP,
    	            "View Device Status",
    	            AuditModules.Action.GET,
    	            "Fetched cached status for device ID: " + id +
    	                    " — online: " + status.isOnline(),
    	            "/api/v1/network-devices/" + id + "/status",
    	            true
    	    );

    	    return ResponseFactory.success(
    	            "Device status loaded",
    	            status
    	    );
    	}

    @Operation(summary = "Get interfaces and connected neighbors for a device",security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{id}/interfaces")
    public ResponseEntity<ApiResponse<List<Map<String, String>>>> getInterfaces(@PathVariable Long id)
    	{
    	    List<Map<String, String>> interfaces = deviceService.getDeviceInterfacesNew(id);

    	    auditLogService.log(
    	            "anonymous",
    	            AuditModules.SYSTEM_SETUP,
    	            "View Device Interfaces",
    	            AuditModules.Action.GET,
    	            "Fetched interfaces for device ID: " + id,
    	            "/api/v1/network-devices/" + id + "/interfaces",
    	            true
    	    );

    	    return ResponseFactory.success(
    	            "Interfaces loaded successfully",
    	            interfaces
    	    );
    	}

    @Operation(summary = "Update a network device", security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<DeviceResponse>> updateDevice(
            @PathVariable Long id, 
            @RequestBody UpdateDeviceRequest request) {
        
        DeviceResponse response = deviceService.updateDevice(id, request);
        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Update Device", AuditModules.Action.PUT,
                "Updated device ID: " + id, "/api/v1/network-devices/" + id, true);
        return ResponseFactory.<DeviceResponse>success("Device updated successfully", response);
    }

    @Operation(summary = "Delete a network device", security = @SecurityRequirement(name = "bearerAuth"))
    @DeleteMapping("/{id}")
    @RequireStepUp
    public ResponseEntity<ApiResponse<Map<String, Object>>> deleteDevice(@PathVariable Long id) {
        Map<String, Object> response = deviceService.deleteDevice(id);
        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Delete Device", AuditModules.Action.DELETE,
                "Deleted device: " + response.get("name") + " (" + response.get("ipAddress") + "), id=" + response.get("id"),
                "/api/v1/network-devices/" + id, true);
        return ResponseFactory.success("Device deleted successfully", response);
    }

    @Operation(summary = "Deactivate a network device (soft delete)", security = @SecurityRequirement(name = "bearerAuth"))
    @PutMapping("/{id}/deactivate")
    public ResponseEntity<ApiResponse<DeviceResponse>> deactivateDevice(@PathVariable Long id) {
        DeviceResponse response = deviceService.deactivateDevice(id);
        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Deactivate Device", AuditModules.Action.PUT,
                "Deactivated MikroTik device: " + response.getName() + " (" + response.getIpAddress() + ")",
                "/api/v1/network-devices/" + id + "/deactivate", true);
        return ResponseFactory.success("Device deactivated successfully", response);
    }
}
