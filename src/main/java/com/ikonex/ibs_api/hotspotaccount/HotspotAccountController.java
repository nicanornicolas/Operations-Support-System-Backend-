package com.ikonex.ibs_api.hotspotaccount;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.AccountPage;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.Credentials;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.CredentialsSent;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.HotspotAccountView;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.Purchase;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Hotspot accounts: one per device (MAC address), created at the device's first payment.
 * Staff of the company (and system administrators); never investors or customers.
 * To extend one device, add time to its latest purchase:
 * POST /api/v1/subscriber-time/hotspot-sessions/{latestPurchase.sessionId}/add-time
 */
@RequiresPermission(menu = "CUSTOMERS")
@RestController
@RequestMapping("/api/v1/hotspot-accounts")
@RequiredArgsConstructor
@Tag(name = "Hotspot Accounts", description = "One account per device, created at its first payment")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class HotspotAccountController {

    private static final String BASE = "/api/v1/hotspot-accounts";

    private final HotspotAccountService service;
    private final AuditLogService auditLogService;

    @GetMapping
    @Operation(summary = "Hotspot accounts of the caller's company, latest payment first",
            description = "search matches username, phone (any spelling) or MAC address; routerId = last router used")
    public ResponseEntity<ApiResponse<AccountPage>> list(@RequestParam(required = false) String search,
                                                         @RequestParam(required = false) Long routerId,
                                                         @RequestParam(defaultValue = "0") int page,
                                                         @RequestParam(defaultValue = "50") int size) {
        return ResponseFactory.success("Hotspot accounts retrieved", service.list(search, routerId, page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "One hotspot account, with its latest purchase")
    public ResponseEntity<ApiResponse<HotspotAccountView>> get(@PathVariable long id) {
        return ResponseFactory.success("Hotspot account retrieved", service.get(id));
    }

    @GetMapping("/{id}/purchases")
    @Operation(summary = "The account's purchases, newest first")
    public ResponseEntity<ApiResponse<List<Purchase>>> purchases(@PathVariable long id,
                                                                 @RequestParam(defaultValue = "50") int limit) {
        return ResponseFactory.success("Purchases retrieved", service.purchases(id, limit));
    }

    @GetMapping("/{id}/credentials")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Show the account's username and PIN (recorded in the audit log)")
    public ResponseEntity<ApiResponse<Credentials>> credentials(@PathVariable long id) {
        Credentials credentials = service.credentials(id);
        audit("Hotspot Account PIN Viewed", "Viewed the PIN of hotspot account " + credentials.username(),
                AuditModules.Action.GET, "/" + id + "/credentials");
        return ResponseFactory.success("Credentials retrieved", credentials);
    }

    @PostMapping("/{id}/send-credentials")
    @Operation(summary = "SMS the username and PIN to the account's phone again")
    public ResponseEntity<ApiResponse<CredentialsSent>> sendCredentials(@PathVariable long id) {
        CredentialsSent sent = service.sendCredentials(id);
        audit("Hotspot Account Credentials Sent", "Sent the credentials of hotspot account " + sent.username()
                + (sent.queued() ? "" : " (not queued: no valid phone or SMS off)"), AuditModules.Action.POST,
                "/" + id + "/send-credentials");
        return ResponseFactory.success(sent.queued() ? "Credentials SMS queued" : "Credentials SMS not sent", sent);
    }

    @PostMapping("/{id}/reset-pin")
    @Operation(summary = "Give the account a new PIN and SMS it")
    public ResponseEntity<ApiResponse<CredentialsSent>> resetPin(@PathVariable long id) {
        CredentialsSent sent = service.resetPin(id);
        audit("Hotspot Account PIN Reset", "Reset the PIN of hotspot account " + sent.username(),
                AuditModules.Action.POST, "/" + id + "/reset-pin");
        return ResponseFactory.success("PIN reset", sent);
    }

    private void audit(String title, String detail, String action, String path) {
        auditLogService.log(SecurityUtils.getCurrentUsername(), AuditModules.CUSTOMER, title, action, detail,
                BASE + path, true);
    }
}
