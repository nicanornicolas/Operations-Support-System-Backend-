package com.ikonex.ibs_api.notification.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.notification.dto.NotificationProviderRequest;
import com.ikonex.ibs_api.notification.dto.NotificationProviderResponse;
import com.ikonex.ibs_api.notification.service.NotificationProviderService;
import com.ikonex.ibs_api.notification.service.SmsSenderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/notification-providers")
public class NotificationProviderController {

    @Autowired
    private NotificationProviderService service;
  
    @Autowired
    private SmsSenderService smsSenderService;

    @Operation(summary = "Create Notification Provider", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping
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
    @PutMapping("/{id}")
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
    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<String>> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.ok(ApiResponse.<String>builder()
                .status(200).success(true)
                .message("Provider deleted successfully")
                .data("OK")
                .timestamp(LocalDateTime.now()).build());
    }
    
    @PostMapping("/test-sms")
    public String testSms() 
    {
    	smsSenderService.sendSms("+265999475698","IBS SMS Test");

        return "SMS sent";
    }
}