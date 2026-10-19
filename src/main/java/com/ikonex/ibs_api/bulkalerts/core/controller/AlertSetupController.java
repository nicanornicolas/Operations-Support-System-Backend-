package com.ikonex.ibs_api.bulkalerts.core.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.ikonex.ibs_api.bulkalerts.core.service.SetupService;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Sending setups (SMS gateway / SMTP credentials) per company.
 * Platform admins pass tenantId=PLATFORM to manage the Ikonex defaults that
 * every company falls back to.
 */
@RestController
@Tag(name = "bulk-alert-setup", description = "SMS and email provider setup per company")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/api/v1/bulk-alerts/setups")
@RequiredArgsConstructor
/** SMS and email provider credentials: system administrators only, like the notification providers. */
@org.springframework.security.access.prepost.PreAuthorize("hasRole('SYSADMIN')")
public class AlertSetupController {

    private final SetupService setups;

    @GetMapping
    public AlertApiResponse<List<SetupResponse>> list(@RequestParam(required = false) String tenantId) {
        return AlertApiResponse.ok("Setups retrieved", setups.list(tenantId));
    }

    @GetMapping("/{id}")
    public AlertApiResponse<SetupResponse> get(@PathVariable Long id) {
        return AlertApiResponse.ok("Setup retrieved", setups.get(id));
    }

    @PostMapping
    public ResponseEntity<AlertApiResponse<SetupResponse>> create(@Valid @RequestBody SetupRequest request) {
        return ResponseEntity.status(201).body(AlertApiResponse.created("Setup created", setups.create(request)));
    }

    @PutMapping("/{id}")
    public AlertApiResponse<SetupResponse> update(@PathVariable Long id, @Valid @RequestBody SetupRequest request) {
        return AlertApiResponse.ok("Setup updated", setups.update(id, request));
    }

    @PostMapping("/{id}/deactivate")
    public AlertApiResponse<SetupResponse> deactivate(@PathVariable Long id) {
        return AlertApiResponse.ok("Setup deactivated", setups.deactivate(id));
    }

    /** SMS: sends a real test SMS to {@code to}. Email: sends to {@code to}, or only checks the login when omitted. */
    @PostMapping("/{id}/test")
    public AlertApiResponse<SetupTestResponse> test(@PathVariable Long id,
                                                    @Valid @RequestBody(required = false) SetupTestRequest request) {
        SetupTestResponse result = setups.test(id, request == null ? null : request.to());
        return new AlertApiResponse<>(200, result.ok(), result.message(), result, result.testedAt(),
                result.ok() ? null : "TEST_FAILED", null);
    }
}
