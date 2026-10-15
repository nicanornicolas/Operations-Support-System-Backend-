package com.ikonex.ibs_api.notification.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.notification.dto.NotificationProviderRequest;
import com.ikonex.ibs_api.notification.dto.NotificationProviderResponse;
import com.ikonex.ibs_api.notification.service.NotificationProviderService;
import com.ikonex.ibs_api.security.stepup.RequireStepUp;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@com.ikonex.ibs_api.platform.tenancy.PlatformWrite("Notification providers are shared by every company")
// Until 2026-10-12 nothing limited this controller: any signed-in account, a customer or an
// investor included, could list the providers with their API key, and change them after
// re-entering its own password. Now the roles that have the Alert Channels screen may
// read them, and only SYSADMIN may change them (owner, 2026-10-12): the providers are
// shared by every company. The API key is shown to SYSADMIN only (see the service). No
// @RequiresPermission yet: that screen's key is not created by a migration, and a key
// missing from menu_items stops the application at start-up.
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
@RestController
@RequestMapping("/api/v1/notification-providers")
public class NotificationProviderController {

    @Autowired
    private NotificationProviderService service;

    @Operation(summary = "Create Notification Provider", security = @SecurityRequirement(name = "bearerAuth"))
    @PreAuthorize("hasRole('SYSADMIN')")
    @PostMapping
    @RequireStepUp
    public ResponseEntity<ApiResponse<NotificationProviderResponse>> create(
            @Valid @RequestBody NotificationProviderRequest request) {
        return ResponseEntity.ok(ApiResponse.<NotificationProviderResponse>builder()
                .status(200).success(true)
                .message("Provider created successfully")
                .data(service.create(request))
                .timestamp(LocalDateTime.now()).build());
    }

    @Operation(summary = "Get All Notification Providers", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping
    public ResponseEntity<ApiResponse<List<NotificationProviderResponse>>> getAll() {
        return ResponseEntity.ok(ApiResponse.<List<NotificationProviderResponse>>builder()
                .status(200).success(true)
                .message("Providers fetched successfully")
                .data(service.getAll())
                .timestamp(LocalDateTime.now()).build());
    }

    @Operation(summary = "Get Provider By ID", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<NotificationProviderResponse>> getById(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.<NotificationProviderResponse>builder()
                .status(200).success(true)
                .message("Provider fetched successfully")
                .data(service.getById(id))
                .timestamp(LocalDateTime.now()).build());
    }

    @Operation(summary = "Get Providers By Channel", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping("/channel/{channel}")
    public ResponseEntity<ApiResponse<List<NotificationProviderResponse>>> getByChannel(
            @PathVariable String channel) {
        return ResponseEntity.ok(ApiResponse.<List<NotificationProviderResponse>>builder()
                .status(200).success(true)
                .message("Providers fetched successfully")
                .data(service.getByChannel(channel))
                .timestamp(LocalDateTime.now()).build());
    }

    @Operation(summary = "Update Notification Provider", security = @SecurityRequirement(name = "bearerAuth"))
    @PreAuthorize("hasRole('SYSADMIN')")
    @PutMapping("/{id}")
    @RequireStepUp
    public ResponseEntity<ApiResponse<NotificationProviderResponse>> update(
            @PathVariable Long id,
            @Valid @RequestBody NotificationProviderRequest request) {
        return ResponseEntity.ok(ApiResponse.<NotificationProviderResponse>builder()
                .status(200).success(true)
                .message("Provider updated successfully")
                .data(service.update(id, request))
                .timestamp(LocalDateTime.now()).build());
    }

    @Operation(summary = "Delete Notification Provider", security = @SecurityRequirement(name = "bearerAuth"))
    @PreAuthorize("hasRole('SYSADMIN')")
    @DeleteMapping("/{id}")
    @RequireStepUp
    public ResponseEntity<ApiResponse<String>> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.ok(ApiResponse.<String>builder()
                .status(200).success(true)
                .message("Provider deleted successfully")
                .data("OK")
                .timestamp(LocalDateTime.now()).build());
    }
}
