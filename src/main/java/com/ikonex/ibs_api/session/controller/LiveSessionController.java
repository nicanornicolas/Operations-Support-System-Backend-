package com.ikonex.ibs_api.session.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.web.RequestIdFilter;
import com.ikonex.ibs_api.session.service.LiveSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RequiresPermission(menu = "nav-network_live-sessions")
@RestController
@RequestMapping("/api/v1/sessions")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Live Sessions", description = "Unified live subscriber sessions")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class LiveSessionController {

    public static final String LIVE_SESSIONS_UNAVAILABLE = "LIVE_SESSIONS_UNAVAILABLE";

    private final LiveSessionService liveSessionService;

    @GetMapping("/live")
    @Operation(summary = "List live PPPoE, Hotspot, and TV sessions",
            description = "Success: HTTP 200, data = LiveSessionListResponse. A valid scope with no sessions returns "
                    + "200 with empty content and zero KPIs. Data source failure: HTTP 503, message "
                    + "LIVE_SESSIONS_UNAVAILABLE, data = {requestId}; the same id is in the X-Request-Id header and the "
                    + "server log. Requesting another company's scope as a non-SYSADMIN: HTTP 403.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
            description = "Live sessions retrieved successfully")
    public ResponseEntity<? extends ApiResponse<?>> getLiveSessions(
            Pageable pageable,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String stationId) {
        try {
            // Tenant scope is resolved once, in LiveSessionService: company users are pinned to
            // their company (a foreign companyId is 403); a SYSADMIN's explicit companyId wins
            // over the tenant switcher. Resolving here as well would drop that explicit choice.
            return ResponseFactory.success("Live sessions retrieved successfully",
                    liveSessionService.listLiveSessions(pageable, companyId, stationId));
        } catch (DataAccessException | org.springframework.transaction.CannotCreateTransactionException ex) {
            // Only data-source failures map to the endpoint's stable code (CannotCreateTransactionException:
            // DB down when the transaction opens). Tenant denials (AccessDeniedException) propagate to the
            // global 403 handler; other errors to the global 500 handler.
            String requestId = RequestIdFilter.currentRequestId();
            log.error("Live sessions unavailable requestId={}", requestId, ex);
            return ResponseFactory.error(HttpStatus.SERVICE_UNAVAILABLE,
                    LIVE_SESSIONS_UNAVAILABLE,
                    Map.of("requestId", requestId));
        }
    }
}
