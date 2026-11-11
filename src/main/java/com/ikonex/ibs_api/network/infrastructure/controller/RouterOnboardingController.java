package com.ikonex.ibs_api.network.infrastructure.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.infrastructure.dto.*;
import com.ikonex.ibs_api.network.infrastructure.service.CompanyAssignmentCascade;
import com.ikonex.ibs_api.network.infrastructure.service.EdgeRouterRemovalService;
import com.ikonex.ibs_api.network.infrastructure.service.InfrastructureService;
import com.ikonex.ibs_api.network.infrastructure.service.ServicePlaneOrchestrator;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.WireGuardService;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.permission.Action;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/network/routers")
@RequiredArgsConstructor
@Slf4j
public class RouterOnboardingController {

    private final InfrastructureService infrastructureService;
    private final NetworkRouterRepository networkRouterRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final AuditLogService auditLogService;
    private final WireGuardService wireGuardService;
    private final TunnelIpAllocator tunnelIpAllocator;
    private final ServicePlaneOrchestrator servicePlaneOrchestrator;
    private final CompanyAssignmentCascade companyAssignmentCascade;
    private final com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard routerScopeGuard;
    private final com.ikonex.ibs_api.network.infrastructure.service.EdgeRouterRemovalService edgeRouterRemovalService;

    @Operation(summary = "Validate router connectivity and extract hardware info", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/validate-connectivity")
    @RequiresPermission(menu = "NETWORK_ROUTERS")
    public ResponseEntity<ApiResponse<RouterValidationResponse>> testAndValidate(@Valid @RequestBody RouterConnectionRequest request) {
        RouterValidationResponse response = infrastructureService.validateRouterConnectivity(request);

        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Validate Router Connectivity",
                AuditModules.Action.POST, "Validated hardware handshake for " + request.getIpAddress(),
                "/api/v1/network/routers/validate-connectivity", true);

        return ResponseFactory.success("Hardware handshake validated successfully", response);
    }

    @Operation(summary = "Onboard router to station and persist to topography", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/onboard")
    @RequiresPermission(menu = "NETWORK_ROUTERS", action = Action.EDIT)
    public ResponseEntity<ApiResponse<NetworkRouter>> onboard(@Valid @RequestBody RouterOnboardRequest request) {
        NetworkRouter response = infrastructureService.onboardRouter(request);

        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Onboard Router",
                AuditModules.Action.POST, "Onboarded router " + response.getName() + " to station " + request.getStationIdxno(),
                "/api/v1/network/routers/onboard", true);

        return ResponseFactory.success("Router successfully onboarded and persisted to topography", response);
    }

    @Operation(summary = "Onboard a MikroTik router via WireGuard VPN tunnel",
            description = "Allocates a tunnel IP, injects the peer, persists config, and returns ZTP script.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/onboard-vpn")
    @RequiresPermission(menu = "NETWORK_ROUTERS", action = Action.EDIT)
    public ResponseEntity<ApiResponse<OnboardRouterVpnResponse>> onboardVpn(@Valid @RequestBody OnboardRouterVpnRequest request) {
        String effectiveCompany = companyAssignmentCascade.resolve(request.getCompanyCode(), request.getStationIdxno());
        String vpnIp = tunnelIpAllocator.allocate("router:" + request.getRouterName());

        wireGuardService.registerMikrotikPeer(request.getMikrotikPublicKey(), vpnIp);

        NetworkRouter router = new NetworkRouter();
        router.setName(request.getRouterName());
        router.setIpAddress(vpnIp);
        router.setVpnIp(vpnIp);
        router.setWireguardPublicKey(request.getMikrotikPublicKey());
        router.setWireguardEnabled(true);
        router.setNodeStatus("PROVISIONING");
        router.setDiscoveryStatus("MANAGED");
        router.setStatus(true);
        router.setCompanyId(effectiveCompany);
        if (request.getStationIdxno() != null) router.setStationIdxno(request.getStationIdxno());
        if (request.getLocation() != null) router.setLocation(request.getLocation());
        if (request.getDescription() != null) router.setNotes(request.getDescription());

        router = networkRouterRepository.save(router);

        String ztpScript = wireGuardService.generateZtpScript(router.getName(), request.getMikrotikPublicKey(), vpnIp);

        OnboardRouterVpnResponse response = OnboardRouterVpnResponse.builder()
                .routerIdxno(router.getIdxno())
                .routerName(router.getName())
                .vpnIp(vpnIp)
                .wireguardPublicKey(request.getMikrotikPublicKey())
                .ztpScript(ztpScript)
                .build();

        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Onboard Router via VPN",
                AuditModules.Action.POST, "Onboarded router " + request.getRouterName() + " via WireGuard VPN \u2192 " + vpnIp,
                "/api/v1/network/routers/onboard-vpn", true);

        return ResponseFactory.created("Router onboarded via VPN. Paste the ZTP script into the MikroTik terminal.", response);
    }

    @Operation(summary = "Retrieve all onboarded routers from inventory", security = @SecurityRequirement(name = "bearerAuth"))
    @GetMapping
    @RequiresPermission(menu = "NETWORK_ROUTERS")
    public ResponseEntity<ApiResponse<List<NetworkRouter>>> getAllRouters() {
        // retired routers are kept for the record but hidden (owner, 2026-10-09)
        List<NetworkRouter> routers = routerScopeGuard.visibleRouters().stream()
                .filter(r -> !"RETIRED".equals(r.getNodeStatus()))
                .toList();

        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Get All Routers",
                AuditModules.Action.GET, "Retrieved router inventory (" + routers.size() + " routers)",
                "/api/v1/network/routers", true);

        return ResponseFactory.success("Router inventory retrieved successfully", routers);
    }

    @Operation(summary = "Provision AAA Service Plane on router",
            description = "Configures an onboarded WireGuard router as a PPPoE/Hotspot NAS.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping("/{routerIdxno}/provision-service-plane")
    @RequiresPermission(menu = "NETWORK_ROUTERS", action = Action.EDIT)
    public ResponseEntity<ApiResponse<Void>> provisionServicePlane(
            @PathVariable Long routerIdxno,
            @Valid @RequestBody ServicePlaneProvisioningRequest request) {

        routerScopeGuard.require(routerIdxno);
        servicePlaneOrchestrator.provisionAaaServicePlane(routerIdxno, request.getTargetLanInterface());

        auditLogService.log("anonymous", AuditModules.SYSTEM_SETUP, "Provision Service Plane",
                AuditModules.Action.POST, "Provisioned AAA/PPPoE on router " + routerIdxno + " interface " + request.getTargetLanInterface(),
                "/api/v1/network/routers/" + routerIdxno + "/provision-service-plane", true);

        return ResponseFactory.success("AAA Service Plane provisioned successfully. Router is now a PPPoE/Hotspot NAS.", null);
    }

    @Operation(summary = "Remove an edge router: retired when it has history, deleted when it has none",
            description = "Owner's rule (2026-10-09, kept 2026-11-11). Its MikroTik record goes through the same rule. "
                    + "A retired router is hidden from this list and its name and tunnel address are free again.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @DeleteMapping("/{idxno}")
    @RequiresPermission(menu = "NETWORK_ROUTERS")
    public ResponseEntity<ApiResponse<Void>> deleteRouter(@PathVariable Long idxno) {
        // a router of another company is "not found" and can never be removed
        NetworkRouter router = routerScopeGuard.require(idxno);
        EdgeRouterRemovalService.Outcome outcome = edgeRouterRemovalService.remove(router);

        auditLogService.log(SecurityUtils.getCurrentUsername(), AuditModules.SYSTEM_SETUP,
                outcome.retired() ? "Retire Edge Router" : "Delete Edge Router", AuditModules.Action.DELETE,
                (outcome.retired() ? "Retired edge router " : "Deleted edge router ") + outcome.name() + " (idxno " + idxno + ")",
                "/api/v1/network/routers/" + idxno, true);
        return ResponseFactory.success(outcome.retired()
                ? "Router retired: it has history, so its record is kept and hidden. Its name and tunnel address are free again."
                : "Router deleted", null);
    }
}