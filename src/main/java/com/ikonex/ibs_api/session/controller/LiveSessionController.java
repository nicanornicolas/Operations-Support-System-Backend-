package com.ikonex.ibs_api.session.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.session.dto.LiveSessionListResponse;
import com.ikonex.ibs_api.session.service.LiveSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sessions")
@RequiredArgsConstructor
@Tag(name = "Live Sessions", description = "Unified live subscriber sessions")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class LiveSessionController {

    private final LiveSessionService liveSessionService;

    @GetMapping("/live")
    @Operation(summary = "List live PPPoE, Hotspot, and TV sessions")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
            description = "Live sessions retrieved successfully")
    public ResponseEntity<ApiResponse<LiveSessionListResponse>> getLiveSessions(
            Pageable pageable,
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) String stationId) {
        return ResponseFactory.success("Live sessions retrieved successfully",
                liveSessionService.listLiveSessions(pageable, companyId, stationId));
    }
}
