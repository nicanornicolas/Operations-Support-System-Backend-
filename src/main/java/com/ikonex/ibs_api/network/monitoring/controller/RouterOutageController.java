package com.ikonex.ibs_api.network.monitoring.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.monitoring.dto.RouterOutageDTO;
import com.ikonex.ibs_api.network.monitoring.service.RouterOutageQueryService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only: staff at the customer care desk need to see that a site is down while they are
 * looking at Live Sessions, so this is open to role 03 as well as the network roles.
 */
@RequiresPermission(menu = "NETWORK_ROUTERS")
@RestController
@RequestMapping("/api/v1/network/outages")
@RequiredArgsConstructor
@Tag(name = "Router Outages", description = "Periods in which a router did not answer health checks")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class RouterOutageController {

    private final RouterOutageQueryService outageQueryService;
    private final RouterScopeGuard routerScopeGuard;
    private final com.ikonex.ibs_api.network.monitoring.service.OutageResponseService outageResponse;
    private final com.ikonex.ibs_api.systemsetup.service.AuditLogService auditLogService;

    @GetMapping
    @Operation(summary = "List router outages",
            description = "Open outages first, then closed ones, newest first. Limited to the caller's company; "
                    + "platform administrators see the company selected in the switcher, or all companies.")
    public ResponseEntity<ApiResponse<List<RouterOutageDTO>>> list(
            @RequestParam(required = false) Long routerId,
            @RequestParam(defaultValue = "false") boolean openOnly,
            @RequestParam(defaultValue = "30") int days) {
        String company = routerScopeGuard.scopeCompany();
        if (routerId != null) {
            routerScopeGuard.require(routerId);
        }
        return ResponseFactory.success("Router outages retrieved",
                outageQueryService.list(company, routerId, openOnly, days));
    }

    @org.springframework.web.bind.annotation.PostMapping("/{outageId}/close")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @Operation(summary = "Close an open outage by hand (administrators)",
            description = "For a retired router or a false alarm. Nothing is given back for it, and it is not "
                    + "reopened until the router has answered again. 409 when already closed.")
    public ResponseEntity<ApiResponse<Void>> close(@org.springframework.web.bind.annotation.PathVariable java.util.UUID outageId,
                                                   @RequestParam(required = false) String reason) {
        requireInScope(outageId);
        String actor = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername();
        outageResponse.closeByHand(outageId, actor);
        audit("Router Outage Closed", "Closed outage " + outageId + " by hand" + suffix(reason), outageId + "/close");
        return ResponseFactory.success("Outage closed", null);
    }

    @org.springframework.web.bind.annotation.PostMapping("/{outageId}/refuse-credit")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
    @Operation(summary = "Refuse the time credit for an outage (administrators)",
            description = "If the time was already given back it is taken back from sessions still running. "
                    + "409 when already refused.")
    public ResponseEntity<ApiResponse<java.util.Map<String, Object>>> refuseCredit(
            @org.springframework.web.bind.annotation.PathVariable java.util.UUID outageId,
            @RequestParam(required = false) String reason) {
        requireInScope(outageId);
        String actor = com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername();
        int reversed = outageResponse.refuseCredit(outageId, actor);
        audit("Router Outage Credit Refused", "Refused credit for outage " + outageId + "; taken back from "
                + reversed + " session(s)" + suffix(reason), outageId + "/refuse-credit");
        return ResponseFactory.success("Credit refused", java.util.Map.of("sessionsReversed", reversed));
    }

    /** Another company's outage is reported as missing, never confirmed. */
    private void requireInScope(java.util.UUID outageId) {
        String owner = outageQueryService.companyOf(outageId);
        String company = routerScopeGuard.scopeCompany();
        if (owner == null || (company != null && !company.equalsIgnoreCase(owner))) {
            throw new com.ikonex.ibs_api.common.exception.ApiException("Outage not found",
                    org.springframework.http.HttpStatus.NOT_FOUND);
        }
    }

    private static String suffix(String reason) {
        return reason == null || reason.isBlank() ? "" : " — " + reason.trim();
    }

    private void audit(String title, String detail, String path) {
        auditLogService.log(com.ikonex.ibs_api.security.SecurityUtils.getCurrentUsername(), "Network", title,
                "POST", detail, "/api/v1/network/outages/" + path, true);
    }
}
