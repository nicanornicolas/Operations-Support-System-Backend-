package com.ikonex.ibs_api.network.lanwatch;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.network.lanwatch.LanWatchDtos.AccessPoint;
import com.ikonex.ibs_api.network.lanwatch.LanWatchDtos.RouterLanDetail;
import com.ikonex.ibs_api.network.lanwatch.LanWatchDtos.RouterLanHealth;
import com.ikonex.ibs_api.network.lanwatch.LanWatchDtos.UpdateAccessPointRequest;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Customer network watch: devices on a wrong address, unauthorised DHCP servers and access
 * points, per router. Reading is open to staff (03) as well, like router outages: the
 * customer care desk needs to know a site is sick before it blames the customer's phone.
 */
@RequiresPermission(menu = "NETWORK_ROUTERS")
@RestController
@RequestMapping("/api/v1/network/lan-health")
@RequiredArgsConstructor
@Tag(name = "Customer Network Watch", description = "What is on the network between each router and its customers")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class LanWatchController {

    private final LanWatchQueryService queryService;
    private final RouterScopeGuard routerScopeGuard;
    private final AuditLogService auditLogService;

    @GetMapping
    @Operation(summary = "Latest customer-network check of every router in scope",
            description = "Routers with a problem first. A router appears once it has been checked at least once; "
                    + "routers without a hotspot are never checked.")
    public ResponseEntity<ApiResponse<List<RouterLanHealth>>> overview() {
        return ResponseFactory.success("Customer network health retrieved",
                queryService.overview(routerScopeGuard.scopeCompany(), null));
    }

    @GetMapping("/router/{routerId}")
    @Operation(summary = "One router: latest check, its access points and the hourly history",
            description = "history: the worst value of each hour over the last `hours` (1 to 720, default 48).")
    public ResponseEntity<ApiResponse<RouterLanDetail>> router(@PathVariable Long routerId,
                                                               @RequestParam(defaultValue = "48") int hours) {
        routerScopeGuard.require(routerId);
        RouterLanHealth health = queryService.overview(null, routerId).stream().findFirst().orElse(null);
        return ResponseFactory.success("Customer network health retrieved",
                new RouterLanDetail(health, queryService.accessPoints(routerId), queryService.history(routerId, hours)));
    }

    @PutMapping("/access-points/{accessPointId}")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @Operation(summary = "Name an access point, or stop or resume watching it")
    public ResponseEntity<ApiResponse<AccessPoint>> update(@PathVariable Long accessPointId,
                                                           @RequestBody UpdateAccessPointRequest request) {
        if (request == null || (request.label() == null && request.watched() == null)) {
            throw new ApiException("Nothing to change.", HttpStatus.BAD_REQUEST);
        }
        routerScopeGuard.require(queryService.routerOf(accessPointId));
        String actor = SecurityUtils.getCurrentUsername();
        AccessPoint updated = queryService.update(accessPointId, request.label(), request.watched(), actor);
        auditLogService.log(actor, "Network", "Access Point Updated", "PUT",
                "Access point " + updated.macAddress() + ": name=" + updated.label() + ", watched=" + updated.watched(),
                "/api/v1/network/lan-health/access-points/" + accessPointId, true);
        return ResponseFactory.success("Access point updated", updated);
    }
}
