package com.ikonex.ibs_api.notification.campaign;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.notification.service.SenderIdentityService;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Bulk email and the sender each company sends under. Works inside one company: a SYSADMIN
 * must have a company selected.
 */
@RestController
@RequestMapping("/api/v1/communications")
@RequiredArgsConstructor
@RequiresPermission(menu = "nav-communications_bulk-email")
public class CommunicationsController {

    private final EmailCampaignService campaigns;
    private final SenderIdentityService senderIdentity;
    private final CompanyAssignment companyAssignment;
    private final TenantRegistry tenantRegistry;
    private final AuditLogService auditLogService;

    @GetMapping("/email/templates")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<List<EmailCampaignService.Template>>> templates() {
        return ResponseFactory.success("Email templates", campaigns.templates());
    }

    @PostMapping("/email/send")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.CREATE)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public ResponseEntity<ApiResponse<EmailCampaignService.SendResult>> send(
            @RequestBody EmailCampaignService.SendRequest request) {
        EmailCampaignService.SendResult result = campaigns.send(request);
        return ResponseFactory.success(result.skipped() == 0
                ? "Email queued for " + result.recipients() + " recipient(s)"
                : "Email queued for " + (result.recipients() - result.skipped()) + " recipient(s); "
                        + result.skipped() + " have no email address", result);
    }

    @GetMapping("/email/campaigns")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<List<EmailCampaignService.CampaignSummary>>> history() {
        return ResponseFactory.success("Email campaigns", campaigns.campaigns());
    }

    /** The SMS sender ID and email sender of the caller's company (empty = NotifyHub's default). */
    @GetMapping("/sender-settings")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public ResponseEntity<ApiResponse<SenderIdentityService.Identity>> senderSettings() {
        return ResponseFactory.success("Sender settings",
                senderIdentity.of(tenantRegistry.getId(companyAssignment.resolveForNewRecord(null))));
    }

    @PutMapping("/sender-settings")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.EDIT)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    public ResponseEntity<ApiResponse<SenderIdentityService.Identity>> updateSenderSettings(
            @RequestBody SenderIdentityService.Identity request) {
        String company = companyAssignment.resolveForNewRecord(null);
        SenderIdentityService.Identity saved = senderIdentity.update(tenantRegistry.getId(company), request);
        auditLogService.log(SecurityUtils.getCurrentUsername(), "COMMUNICATIONS", "Sender settings", "UPDATE",
                "Sender settings of " + company + " set: SMS sender ID " + show(saved.smsSenderId())
                        + ", email from " + show(saved.emailFrom()) + ", reply-to " + show(saved.emailReplyTo()),
                "SENDER_SETTINGS", true);
        return ResponseFactory.success("Sender settings saved", saved);
    }

    private static String show(String value) {
        return value == null ? "(NotifyHub default)" : value;
    }
}
