package com.ikonex.ibs_api.notification.audience;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** SMS & Emails: the company's network to choose recipients from, and SMS to chosen customers. */
@RestController
@RequestMapping("/api/v1/communications")
@RequiredArgsConstructor
@RequiresPermission(menu = "nav-communications_bulk-email")
public class AudienceController {

    private final NetworkAudienceService audience;
    private final SmsNoticeService notices;
    private final AuditLogService auditLogService;

    @GetMapping("/audience/tree")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<NetworkAudienceService.Tree>> tree() {
        return ResponseFactory.success("Network", audience.tree(notices.company().tenantId()));
    }

    @PostMapping("/audience/people")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<NetworkAudienceService.Listing>> people(@RequestBody(required = false) AudienceScope scope) {
        return ResponseFactory.success("Recipients", audience.listing(notices.company().tenantId(), scope));
    }

    @PostMapping("/sms/send")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.CREATE)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    public ResponseEntity<ApiResponse<SmsNoticeService.SendResult>> sendSms(@RequestBody SmsNoticeService.SendRequest request) {
        String actor = SecurityUtils.getCurrentUsername();
        SmsNoticeService.SendResult result = notices.send(request, actor);
        auditLogService.log(actor, "COMMUNICATIONS", "SMS notice", "CREATE",
                "SMS notice " + result.noticeId() + " queued for " + result.recipients() + " number(s)"
                        + (result.skippedNoPhone() > 0 ? ", " + result.skippedNoPhone() + " without a mobile number" : ""),
                "SMS_NOTICE", true);
        return ResponseFactory.success("SMS queued for " + result.recipients() + " number(s)", result);
    }

    @GetMapping("/sms/notices")
    @RequiresPermission(menu = "nav-communications_bulk-email", action = Action.VIEW)
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
    public ResponseEntity<ApiResponse<List<SmsNoticeService.Notice>>> history() {
        return ResponseFactory.success("SMS sent", notices.notices());
    }
}
