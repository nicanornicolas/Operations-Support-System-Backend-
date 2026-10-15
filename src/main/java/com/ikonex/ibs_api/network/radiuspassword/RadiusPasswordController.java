package com.ikonex.ibs_api.network.radiuspassword;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdiscovery.dto.RouterActionRequest;
import com.ikonex.ibs_api.networkdiscovery.dto.RouterActionResponse;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.enums.RouterActionType;
import com.ikonex.ibs_api.networkdiscovery.service.NetworkRouterService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Which RADIUS password each router holds, and the one-click way to bring every router up to
 * date after the password is rotated (the step the rotation of 2026-10-11 missed).
 */
@RequiresPermission(menu = "NETWORK_ROUTERS")
@RestController
@RequestMapping("/api/v1/network/radius-password")
@RequiredArgsConstructor
@Tag(name = "RADIUS password", description = "Whether each router holds the server's current RADIUS password")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
public class RadiusPasswordController {

    private final RadiusPasswordTracker tracker;
    private final RouterScopeGuard routerScopeGuard;
    private final NetworkRouterService networkRouterService;
    private final AuditLogService auditLogService;
    private final JdbcTemplate jdbcTemplate;
    private final com.ikonex.ibs_api.security.stepup.StepUpTokenVerifier stepUpTokenVerifier;

    @Schema(description = "One router's RADIUS password state.")
    public record RouterPassword(Long routerId, String routerName, String companyId,
                                 @Schema(description = "CURRENT, OUT_OF_DATE or UNKNOWN") String status,
                                 Instant setAt, String setBy,
                                 @Schema(description = "False when the system cannot log in to the router, so Reprovision cannot reach it.")
                                 boolean reachableForReprovision) {
    }

    public record Overview(@Schema(description = "Fingerprint of the server's password (first 8 hex of SHA-256), "
            + "the same value the ops scripts print. Never the password.") String currentFingerprint,
                           List<RouterPassword> routers) {
    }

    public record RolloutResult(Long routerId, String routerName, boolean done, String message) {
    }

    @GetMapping
    @Operation(summary = "RADIUS password state of every router in scope, out-of-date first")
    public ResponseEntity<ApiResponse<Overview>> overview() {
        List<RouterPassword> routers = new ArrayList<>();
        for (NetworkRouter router : active()) {
            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT radius_secret_fp, radius_secret_set_at, radius_secret_set_by FROM network_routers WHERE idxno = ?",
                    router.getIdxno());
            java.sql.Timestamp at = (java.sql.Timestamp) row.get("radius_secret_set_at");
            routers.add(new RouterPassword(router.getIdxno(), router.getName(), router.getCompanyId(),
                    tracker.statusOf((String) row.get("radius_secret_fp")).name(),
                    at == null ? null : at.toInstant(), (String) row.get("radius_secret_set_by"), canLogIn(router)));
        }
        routers.sort(java.util.Comparator.comparingInt((RouterPassword r) -> switch (r.status()) {
            case "OUT_OF_DATE" -> 0;
            case "UNKNOWN" -> 1;
            default -> 2;
        }).thenComparing(RouterPassword::routerName, java.util.Comparator.nullsLast(String::compareTo)));
        boolean sysadmin = SecurityUtils.isPlatformAdmin();
        return ResponseFactory.success("RADIUS password state retrieved",
                new Overview(sysadmin ? tracker.currentFingerprint() : null, routers));
    }

    @PostMapping("/reprovision")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN')")
    @Operation(summary = "Reprovision every router whose RADIUS password is not the current one (system administrators)",
            description = "Runs Reprovision Router on each router in scope that is OUT_OF_DATE, and also UNKNOWN unless "
                    + "includeUnknown=false. Needs the step-up token, like a single Reprovision. Routers the system cannot "
                    + "log in to are reported, not tried. Run this after every password rotation.")
    public ResponseEntity<ApiResponse<List<RolloutResult>>> reprovision(
            @RequestHeader(value = "X-Step-Up-Token", required = false) String stepUpToken,
            @RequestParam(defaultValue = "true") boolean includeUnknown) {
        // checked once here, so a missing step-up answers 428 and the dashboard asks for it
        stepUpTokenVerifier.verify(stepUpToken, SecurityUtils.getCurrentUsername());
        List<RolloutResult> results = new ArrayList<>();
        for (NetworkRouter router : active()) {
            String fp = jdbcTemplate.queryForObject(
                    "SELECT radius_secret_fp FROM network_routers WHERE idxno = ?", String.class, router.getIdxno());
            RadiusPasswordTracker.Status status = tracker.statusOf(fp);
            if (status == RadiusPasswordTracker.Status.CURRENT
                    || (status == RadiusPasswordTracker.Status.UNKNOWN && !includeUnknown)) {
                continue;
            }
            if (!canLogIn(router)) {
                results.add(new RolloutResult(router.getIdxno(), router.getName(), false,
                        "Not tried: the system has no working login for this router. Fix its login, then reprovision it."));
                continue;
            }
            RouterActionRequest request = new RouterActionRequest();
            request.setAction(RouterActionType.REPROVISION);
            request.setNotes("RADIUS password rollout");
            try {
                RouterActionResponse response = networkRouterService.executeAction(router.getIdxno(), request, stepUpToken);
                boolean ok = "SUCCESS".equals(response.getExecutionStatus());
                results.add(new RolloutResult(router.getIdxno(), router.getName(), ok,
                        ok ? "Reprovisioned with the current password" : String.valueOf(response.getError())));
            } catch (RuntimeException ex) {
                results.add(new RolloutResult(router.getIdxno(), router.getName(), false, ex.getMessage()));
            }
        }
        long done = results.stream().filter(RolloutResult::done).count();
        auditLogService.log(SecurityUtils.getCurrentUsername(), "Network", "RADIUS Password Rollout", "POST",
                "Reprovisioned " + done + " of " + results.size() + " router(s) with the current RADIUS password",
                "/api/v1/network/radius-password/reprovision", true);
        return ResponseFactory.success("Rollout finished: " + done + " of " + results.size() + " router(s) updated", results);
    }

    private List<NetworkRouter> active() {
        return routerScopeGuard.visibleRouters().stream()
                .filter(r -> !"RETIRED".equalsIgnoreCase(r.getNodeStatus()))
                .filter(r -> !"CPE".equalsIgnoreCase(r.getRouterRole()))
                .toList();
    }

    private static boolean canLogIn(NetworkRouter router) {
        return router.getRouterPassword() != null && !router.getRouterPassword().isBlank()
                && "AUTHENTICATED".equalsIgnoreCase(router.getAuthenticationStatus());
    }
}
