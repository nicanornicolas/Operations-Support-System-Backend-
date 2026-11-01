package com.ikonex.ibs_api.notification.promo;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.notification.audience.AudienceScope;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Promotional SMS of the company in scope. Drafts: SYSADMIN, 01, 02. Send and cancel: SYSADMIN, 01.
 * Opt-outs are recorded by any staff member who takes the customer's call (01, 02, 03).
 */
@RequiresPermission(menu = "nav-communications_bulk-email")
@RestController
@RequestMapping("/api/v1/communications/promotions")
@RequiredArgsConstructor
@Tag(name = "Promotional SMS", description = "Promotions to the company's customers, and the numbers that opted out")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class PromoController {

    private final PromoService service;
    private final AuditLogService audit;

    /** {@code scope}: the part of the network it goes to; absent = the whole company. */
    public record DraftRequest(String name, String message, AudienceScope scope) {
    }

    public record PreviewRequest(String message, AudienceScope scope) {
    }

    public record OptOutRequest(String phone, String channel, String note) {
    }

    @PostMapping("/preview")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Who would receive this message, how many SMS and what it would cost, with the opt-out line added")
    public ResponseEntity<ApiResponse<PromoService.Preview>> preview(@RequestBody PreviewRequest request) {
        return ResponseFactory.success("Preview ready", service.preview(request == null ? null : request.message(),
                request == null ? null : request.scope()));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "The company's promotions, newest first, with how many were sent, failed or are waiting")
    public ResponseEntity<ApiResponse<List<PromoStore.Campaign>>> campaigns() {
        return ResponseFactory.success("Promotions retrieved", service.campaigns());
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Save a draft promotion")
    public ResponseEntity<ApiResponse<PromoStore.Campaign>> create(@RequestBody DraftRequest request) {
        return ResponseFactory.success("Draft saved",
                service.createDraft(request.name(), request.message(), request.scope(), SecurityUtils.getCurrentUsername()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Change a draft")
    public ResponseEntity<ApiResponse<PromoStore.Campaign>> update(@PathVariable long id, @RequestBody DraftRequest request) {
        return ResponseFactory.success("Draft saved", service.updateDraft(id, request.name(), request.message(), request.scope()));
    }

    @PostMapping("/{id}/send")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @Operation(summary = "Send a draft to everyone in the audience",
            description = "Queued at the lowest priority: operational SMS first, 08:00-19:00 only, within the daily limit.")
    public ResponseEntity<ApiResponse<PromoStore.Campaign>> send(@PathVariable long id) {
        String actor = SecurityUtils.getCurrentUsername();
        PromoStore.Campaign sent = service.send(id, actor);
        audit.log(actor, "Communications", "Promotion Sent", "POST",
                "Promotion '" + sent.name() + "' queued for " + sent.recipients() + " recipients",
                "/api/v1/communications/promotions/" + id + "/send", true);
        return ResponseFactory.success("Promotion queued", sent);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @Operation(summary = "Cancel a promotion: what is still waiting is withdrawn; what was sent stays sent")
    public ResponseEntity<ApiResponse<PromoStore.Campaign>> cancel(@PathVariable long id) {
        String actor = SecurityUtils.getCurrentUsername();
        PromoStore.Campaign cancelled = service.cancel(id, actor);
        audit.log(actor, "Communications", "Promotion Cancelled", "POST",
                "Promotion '" + cancelled.name() + "' cancelled", "/api/v1/communications/promotions/" + id + "/cancel", true);
        return ResponseFactory.success("Promotion cancelled", cancelled);
    }

    @GetMapping("/opt-outs")
    @Operation(summary = "Numbers that asked not to receive promotions")
    public ResponseEntity<ApiResponse<List<PromoStore.OptOut>>> optOuts() {
        return ResponseFactory.success("Opt-outs retrieved", service.optOuts());
    }

    @PostMapping("/opt-outs")
    @Operation(summary = "Record that a customer asked not to receive promotions",
            description = "channel: CALL, WHATSAPP, IN_PERSON or OTHER. Any promotion still waiting for that number is withdrawn.")
    public ResponseEntity<ApiResponse<Map<String, Integer>>> addOptOut(@RequestBody OptOutRequest request) {
        String actor = SecurityUtils.getCurrentUsername();
        int withdrawn = service.addOptOut(request.phone(), request.channel(), request.note(), actor);
        audit.log(actor, "Communications", "Promotion Opt-out", "POST",
                "Opt-out recorded for " + PromoText.local(PromoText.normalise(request.phone())),
                "/api/v1/communications/promotions/opt-outs", true);
        return ResponseFactory.success("Opt-out recorded", Map.of("withdrawn", withdrawn));
    }

    @DeleteMapping("/opt-outs/{id}")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @Operation(summary = "Remove an opt-out recorded by mistake")
    public ResponseEntity<ApiResponse<Void>> removeOptOut(@PathVariable long id) {
        String actor = SecurityUtils.getCurrentUsername();
        service.removeOptOut(id);
        audit.log(actor, "Communications", "Promotion Opt-out Removed", "DELETE", "Opt-out " + id + " removed",
                "/api/v1/communications/promotions/opt-outs/" + id, true);
        return ResponseFactory.success("Opt-out removed", null);
    }
}
