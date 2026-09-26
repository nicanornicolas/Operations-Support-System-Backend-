package com.ikonex.ibs_api.network.ipam.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.ipam.dto.IpMappingResponse;
import com.ikonex.ibs_api.network.ipam.dto.IpPoolResponse;
import com.ikonex.ibs_api.network.ipam.service.NetworkIpPoolService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/network")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "IPAM & IP Mappings", description = "IP Address Management, Pool utilization, and Subscriber IP mappings")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")
public class IpMappingController {

    private final JdbcTemplate jdbcTemplate;
    private final NetworkIpPoolService ipPoolService;

    @GetMapping("/ip-mappings")
    @Operation(summary = "List active IP-to-subscriber bindings from RADIUS and PPPoE sessions")
    public ResponseEntity<ApiResponse<Page<IpMappingResponse>>> getIpMappings(
            @RequestParam(required = false) String serviceType,
            @RequestParam(required = false) String searchIp,
            Pageable pageable) {

        String sql = """
            SELECT 
                framedipaddress::text AS ip,
                callingstationid AS mac,
                username,
                servicetype AS service,
                calledstationid AS station,
                acctstarttime AS last_seen,
                CASE WHEN acctstoptime IS NULL THEN 'ONLINE' ELSE 'EXPIRED' END AS status
            FROM radacct 
            WHERE framedipaddress IS NOT NULL
              AND (?::text IS NULL OR framedipaddress::text LIKE ?::text)
            ORDER BY acctstarttime DESC
            LIMIT ? OFFSET ?
            """;

        String searchPattern = (searchIp != null && !searchIp.isBlank()) ? "%" + searchIp.trim() + "%" : null;

        List<IpMappingResponse> items = jdbcTemplate.query(sql, (rs, rowNum) -> IpMappingResponse.builder()
                .ipAddress(rs.getString("ip"))
                .macAddress(rs.getString("mac"))
                .username(rs.getString("username"))
                .serviceType(rs.getString("service") != null ? rs.getString("service") : "PPPOE")
                .stationName(rs.getString("station"))
                .status(rs.getString("status"))
                .lastSeen(rs.getTimestamp("last_seen") != null ? rs.getTimestamp("last_seen").toLocalDateTime() : LocalDateTime.now())
                .build(),
                searchPattern, searchPattern,
                pageable.getPageSize(), pageable.getOffset()
        );

        Long totalCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM radacct WHERE framedipaddress IS NOT NULL", Long.class);

        Page<IpMappingResponse> page = new PageImpl<>(items, pageable, totalCount != null ? totalCount : items.size());
        return ResponseFactory.success("IP mappings retrieved successfully", page);
    }

    @GetMapping("/ip-pools")
    @Operation(summary = "List configured IP pools and live utilization stats",
            description = "Tenant scoped: a pool belongs to COALESCE(pool.company_id, device.company_id); non-SYSADMIN "
                    + "callers see only their company's pools, an unscoped SYSADMIN sees all (including unowned pools). "
                    + "Usage counting, capacity, freshness and invariants are documented on IpPoolResponse. A pool whose "
                    + "probe fails or whose subnet is invalid is still returned with probeStatus/stale/probeError; it "
                    + "never fails the whole list.")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
            description = "IP pools retrieved successfully",
            content = @io.swagger.v3.oas.annotations.media.Content(array = @io.swagger.v3.oas.annotations.media.ArraySchema(
                    schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = IpPoolResponse.class))))
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<List<IpPoolResponse>>> getIpPools() {
        return ResponseFactory.success("IP pools retrieved successfully", ipPoolService.listAllPoolsAsDto());
    }
}
