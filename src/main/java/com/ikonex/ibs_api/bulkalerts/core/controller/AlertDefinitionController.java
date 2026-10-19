package com.ikonex.ibs_api.bulkalerts.core.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.ikonex.ibs_api.bulkalerts.core.domain.AlertStatus;
import com.ikonex.ibs_api.bulkalerts.core.service.*;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertAudienceProvider;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Alerts (templates for triggered alerts, and campaigns) plus the wizard steps:
 * Audience (audiences, audiences/preview), Compose (types, alerts),
 * Preview (alerts/{id}/preview) and Send (alerts/{id}/send).
 */
@RestController
@Tag(name = "bulk-alert-templates", description = "Alert types, templates, audiences and campaigns")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/api/v1/bulk-alerts")
@RequiredArgsConstructor
/** Templates and campaigns message a company's customers: system administrators, company admins and management. */
@org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('SYSADMIN','01','02')")
public class AlertDefinitionController {

    private final AlertDefinitionService alerts;
    private final AlertTypeService types;
    private final AudienceService audiences;
    private final CampaignService campaigns;
    private final TenantScope scope;

    @GetMapping("/types")
    public AlertApiResponse<List<TypeResponse>> types() {
        scope.requireManager();
        List<TypeResponse> list = types.listActive().stream()
                .map(t -> TypeResponse.of(t, new ArrayList<>(types.allowedPlaceholders(t))))
                .toList();
        return AlertApiResponse.ok("Alert types retrieved", list);
    }

    @GetMapping("/alerts")
    public AlertApiResponse<PageResponse<AlertResponse>> list(@RequestParam(required = false) String tenantId,
                                                              @RequestParam(required = false) String type,
                                                              @RequestParam(required = false) AlertStatus status,
                                                              @RequestParam(defaultValue = "0") int page,
                                                              @RequestParam(defaultValue = "20") int size) {
        return AlertApiResponse.ok("Alerts retrieved", alerts.list(tenantId, type, status, page, size));
    }

    @GetMapping("/alerts/{id}")
    public AlertApiResponse<AlertResponse> get(@PathVariable Long id) {
        return AlertApiResponse.ok("Alert retrieved", alerts.get(id));
    }

    @PostMapping("/alerts")
    public ResponseEntity<AlertApiResponse<AlertResponse>> create(@Valid @RequestBody AlertRequest request) {
        return ResponseEntity.status(201).body(AlertApiResponse.created("Alert saved as draft", alerts.create(request)));
    }

    @PutMapping("/alerts/{id}")
    public AlertApiResponse<AlertResponse> update(@PathVariable Long id, @Valid @RequestBody AlertRequest request) {
        return AlertApiResponse.ok("Alert updated", alerts.update(id, request));
    }

    @PostMapping("/alerts/{id}/activate")
    public AlertApiResponse<AlertResponse> activate(@PathVariable Long id) {
        return AlertApiResponse.ok("Alert activated", alerts.activate(id));
    }

    @PostMapping("/alerts/{id}/pause")
    public AlertApiResponse<AlertResponse> pause(@PathVariable Long id) {
        return AlertApiResponse.ok("Alert paused", alerts.pause(id));
    }

    @PostMapping("/alerts/{id}/archive")
    public AlertApiResponse<AlertResponse> archive(@PathVariable Long id) {
        return AlertApiResponse.ok("Alert archived", alerts.archive(id));
    }

    /** Copy (e.g. a platform starter template) into a company as a new draft. */
    @PostMapping("/alerts/{id}/copy")
    public ResponseEntity<AlertApiResponse<AlertResponse>> copy(@PathVariable Long id,
                                                                @RequestParam(required = false) String tenantId) {
        return ResponseEntity.status(201).body(AlertApiResponse.created("Alert copied as draft", alerts.copy(id, tenantId)));
    }

    @PostMapping("/alerts/{id}/preview")
    public AlertApiResponse<PreviewResponse> preview(@PathVariable Long id,
                                                     @RequestBody(required = false) PreviewRequest request) {
        return AlertApiResponse.ok("Preview rendered", alerts.preview(id, request));
    }

    /**
     * Wizard "Send now". Optional body picks the recipients for this send only
     * (emails/phones, or an audience); without a body the saved audience is used.
     * Returns the batch immediately; poll GET /batches/{id} for progress.
     */
    @PostMapping("/alerts/{id}/send")
    public ResponseEntity<AlertApiResponse<BatchResponse>> send(@PathVariable Long id,
                                                                @Valid @RequestBody(required = false) SendRequest request) {
        return ResponseEntity.accepted().body(new AlertApiResponse<>(202, true, "Campaign queued for sending",
                campaigns.sendNow(id, request), java.time.LocalDateTime.now(), null, null));
    }

    @GetMapping("/audiences")
    public AlertApiResponse<List<AlertAudienceProvider.AudienceDefinition>> audiences() {
        scope.requireManager();
        return AlertApiResponse.ok("Audiences retrieved", audiences.definitions());
    }

    @PostMapping("/audiences/preview")
    public AlertApiResponse<AudiencePreviewResponse> previewAudience(@Valid @RequestBody AudiencePreviewRequest request) {
        String tenant = scope.operationalTenant(request.tenantId());
        return AlertApiResponse.ok("Audience counted",
                audiences.preview(tenant, request.audienceType().trim().toUpperCase(), request.filter()));
    }
}
