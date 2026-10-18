package com.ikonex.ibs_api.bulkalerts.core.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus;
import com.ikonex.ibs_api.bulkalerts.core.domain.TriggerSource;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertOptout;
import com.ikonex.ibs_api.bulkalerts.core.service.AlertDispatcher;
import com.ikonex.ibs_api.bulkalerts.core.service.CampaignService;
import com.ikonex.ibs_api.bulkalerts.core.service.DeliveryHistoryService;
import com.ikonex.ibs_api.bulkalerts.core.service.OptoutService;
import com.ikonex.ibs_api.bulkalerts.core.service.TenantScope;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertEvent;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/** Trigger API, delivery history (batches and logs) and marketing opt-outs. */
@RestController
@Tag(name = "bulk-alert-main", description = "Send alerts, delivery history, retries and opt-outs")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/api/v1/bulk-alerts")
@RequiredArgsConstructor
/** Sending, delivery history and opt-outs: system administrators, company admins and management. */
@org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('SYSADMIN','01','02')")
public class AlertDeliveryController {

    private final AlertDispatcher dispatcher;
    private final CampaignService campaigns;
    private final DeliveryHistoryService history;
    private final OptoutService optouts;
    private final TenantScope scope;

    /**
     * Bulk send in one step: message + recipients, no template needed.
     * Returns the batch immediately; poll GET /batches/{id} for progress.
     */
    @PostMapping("/send")
    public ResponseEntity<AlertApiResponse<BatchResponse>> send(@Valid @RequestBody BulkSendRequest request) {
        return ResponseEntity.accepted().body(new AlertApiResponse<>(202, true, "Bulk message queued for sending",
                campaigns.sendDirect(request), java.time.LocalDateTime.now(), null, null));
    }

    /** Fire a trigger with explicit recipients (other services, integrations, testing). */
    @PostMapping("/trigger")
    public ResponseEntity<AlertApiResponse<TriggerResponse>> trigger(@Valid @RequestBody TriggerRequest request) {
        String tenant = scope.writeTenant(request.tenantId());
        AlertEvent.Builder event = AlertEvent.builder(request.typeCode().trim().toUpperCase(Locale.ROOT))
                .tenant(tenant)
                .daysBefore(request.daysBefore())
                .reference(request.referenceType(), request.referenceId())
                .idempotencyKey(request.idempotencyKey() == null ? null : "API:" + request.idempotencyKey())
                .source(TriggerSource.API);
        if (request.variables() != null) {
            request.variables().forEach(event::variable);
        }
        if (request.sensitiveKeys() != null && request.variables() != null) {
            request.sensitiveKeys().forEach(k -> event.sensitive(k, request.variables().get(k)));
        }
        for (TriggerRequest.RecipientDto r : request.recipients()) {
            String target = r.target() == null || r.target().isBlank() ? "CUSTOMER" : r.target().trim().toUpperCase(Locale.ROOT);
            event.recipient(target, new AlertRecipient(r.name(), r.phone(), r.email(), r.userRef(), r.variables()));
        }
        AlertDispatcher.Result result = dispatcher.dispatch(event.build());
        TriggerResponse body = TriggerResponse.of(result);
        boolean ok = result.status() == AlertDispatcher.Status.QUEUED;
        int status = ok ? 202 : result.status() == AlertDispatcher.Status.FAILED ? 500 : 200;
        return ResponseEntity.status(status).body(new AlertApiResponse<>(status, ok,
                ok ? "Alert queued" : result.detail(), body, java.time.LocalDateTime.now(),
                ok ? null : result.status().name(), null));
    }

    @GetMapping("/batches")
    public AlertApiResponse<PageResponse<BatchResponse>> batches(@RequestParam(required = false) String tenantId,
                                                                 @RequestParam(required = false) Long alertId,
                                                                 @RequestParam(defaultValue = "0") int page,
                                                                 @RequestParam(defaultValue = "20") int size) {
        return AlertApiResponse.ok("Batches retrieved", history.batches(tenantId, alertId, page, size));
    }

    @GetMapping("/batches/{id}")
    public AlertApiResponse<BatchResponse> batch(@PathVariable Long id) {
        return AlertApiResponse.ok("Batch retrieved", history.batch(id));
    }

    @GetMapping("/logs")
    public AlertApiResponse<PageResponse<LogResponse>> logs(
            @RequestParam(required = false) String tenantId,
            @RequestParam(required = false) AlertChannel channel,
            @RequestParam(required = false) DeliveryStatus status,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Long alertId,
            @RequestParam(required = false) Long batchId,
            @RequestParam(required = false) String recipient,
            @RequestParam(required = false) String referenceType,
            @RequestParam(required = false) String referenceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        DeliveryHistoryService.LogFilter filter = new DeliveryHistoryService.LogFilter(tenantId, channel, status, type,
                alertId, batchId, recipient, referenceType, referenceId, from, to);
        return AlertApiResponse.ok("Logs retrieved", history.logs(filter, page, size));
    }

    @GetMapping("/logs/{id}")
    public AlertApiResponse<LogResponse> log(@PathVariable Long id) {
        return AlertApiResponse.ok("Log retrieved", history.log(id));
    }

    @PostMapping("/logs/{id}/retry")
    public AlertApiResponse<LogResponse> retry(@PathVariable Long id) {
        return AlertApiResponse.ok("Message queued for retry", history.retry(id));
    }

    @GetMapping("/optouts")
    public AlertApiResponse<List<BulkAlertOptout>> optouts(@RequestParam(required = false) String tenantId) {
        return AlertApiResponse.ok("Opt-outs retrieved", optouts.list(tenantId));
    }

    @PostMapping("/optouts")
    public ResponseEntity<AlertApiResponse<BulkAlertOptout>> addOptout(@Valid @RequestBody OptoutRequest request) {
        return ResponseEntity.status(201).body(AlertApiResponse.created("Recipient opted out", optouts.add(request)));
    }

    @DeleteMapping("/optouts/{id}")
    public AlertApiResponse<Void> removeOptout(@PathVariable Long id) {
        optouts.remove(id);
        return AlertApiResponse.ok("Opt-out removed", null);
    }
}
