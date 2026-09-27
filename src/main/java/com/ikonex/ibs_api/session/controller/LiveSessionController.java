package com.ikonex.ibs_api.session.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.session.dto.LiveSessionListResponse;
import com.ikonex.ibs_api.session.service.LiveSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/sessions")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Live Sessions", description = "Unified live subscriber sessions")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class LiveSessionController {

    private final LiveSessionService liveSessionService;
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;

    @GetMapping("/live")
    @Operation(summary = "List live PPPoE, Hotspot, and TV sessions")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
            description = "Live sessions retrieved successfully")
    public ResponseEntity<? extends ApiResponse<?>> getLiveSessions(
            Pageable pageable,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String stationId) {
        try {
            // Server-side tenant scope: company users are pinned to their company (a
            // foreign companyId is refused); platform admins follow the tenant switcher.
            String scopedCompany = scopedQueryService.resolveEffectiveCompanyScope(blankToNull(companyId));
            return ResponseFactory.success("Live sessions retrieved successfully",
                    liveSessionService.listLiveSessions(pageable, scopedCompany, stationId));
        } catch (org.springframework.security.access.AccessDeniedException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            String requestId = UUID.randomUUID().toString();
            log.error("Live sessions unavailable requestId={}", requestId, ex);
            return ResponseFactory.error(HttpStatus.SERVICE_UNAVAILABLE,
                    "LIVE_SESSIONS_UNAVAILABLE",
                    Map.of("requestId", requestId));
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
