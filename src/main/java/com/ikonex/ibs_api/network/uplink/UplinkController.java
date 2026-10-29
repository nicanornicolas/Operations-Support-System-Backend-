package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.monitoring.service.RouterLiveService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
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
 * Router uplink: is each router's internet source (Starlink and others) working? Reading is open
 * to staff (03) as well, like the customer network watch: customer care must know a site has no
 * internet before blaming a customer's phone or a failed payment on it.
 */
@RequiresPermission(menu = "NETWORK_ROUTERS")
@RestController
@RequestMapping("/api/v1/network/uplink")
@RequiredArgsConstructor
@Tag(name = "Router Uplink", description = "Whether each router's internet source is up, slow or down")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class UplinkController {

    private final UplinkStore store;
    private final RouterUplinkCollector collector;
    private final RouterContactService contactService;
    private final RouterScopeGuard routerScopeGuard;
    private final AuditLogService auditLogService;

    @GetMapping
    @Operation(summary = "Latest uplink check of every router in scope, worst first",
            description = "Checked every minute. status: UP, SLOW, DEGRADED, TUNNEL_FAULT, DOWN or UNKNOWN; reason says "
                    + "why. SLOW and DEGRADED are judged from the router's pings over the last 15 minutes against its "
                    + "own latency when quiet (baselineMs). drift names configuration that disagrees with the real "
                    + "uplink (uplinkInterface). Includes failed and unconfirmed hotspot purchases of the last 24 hours "
                    + "per router.")
    public ResponseEntity<ApiResponse<List<UplinkStore.Check>>> overview() {
        return ResponseFactory.success("Router uplink status retrieved",
                store.latest(routerScopeGuard.scopeCompany(), null));
    }

    @GetMapping("/router/{routerId}/history")
    @Operation(summary = "One router's uplink checks over the last `hours` (1 to 336, default 24), newest first")
    public ResponseEntity<ApiResponse<List<UplinkStore.Check>>> history(@PathVariable Long routerId,
                                                                        @RequestParam(defaultValue = "24") int hours) {
        routerScopeGuard.require(routerId);
        return ResponseFactory.success("Router uplink history retrieved", store.history(routerId, hours));
    }

    @GetMapping("/router/{routerId}/contact")
    @Operation(summary = "When the system last heard from one router, by each channel, and what to do about a silence",
            description = "Management tunnel, customer sign-ins, login to the router, public address and its changes, "
                    + "the server's tunnel and the router record's key, and the latest setup command. findings are "
                    + "plain-language, worst first (RED, AMBER, INFO). Read from stored checks and the server; "
                    + "nothing is read from the router.")
    public ResponseEntity<ApiResponse<RouterContact>> contact(@PathVariable Long routerId) {
        return ResponseFactory.success("Router contact retrieved",
                contactService.contact(routerScopeGuard.require(routerId)));
    }

    @PostMapping("/router/{routerId}/check")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Check one router's uplink now",
            description = "Runs the same check as the automatic one, from inside the router where the tunnel is up. "
                    + "Presses within 15 seconds of a check get that check. Takes up to about 30 seconds.")
    public ResponseEntity<ApiResponse<UplinkStore.Check>> checkNow(@PathVariable Long routerId) {
        String actor = SecurityUtils.getCurrentUsername();
        // the access check and the check itself run off this request, so no pooled connection
        // is held while the router answers
        RouterLiveService.onOwnConnection(() -> routerScopeGuard.require(routerId));
        UplinkStore.Check check;
        try {
            check = collector.checkNow(routerId, actor);
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new ApiException(e.getMessage(), HttpStatus.GATEWAY_TIMEOUT);
        }
        auditLogService.log(actor, "Network", "Uplink Checked", "POST",
                "Uplink check of " + check.routerName() + ": " + check.status() + " (" + check.reason() + ")",
                "/api/v1/network/uplink/router/" + routerId + "/check", true);
        return ResponseFactory.success("Router uplink checked", check);
    }
}
