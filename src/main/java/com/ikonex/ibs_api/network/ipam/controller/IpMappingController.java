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
    private final com.ikonex.ibs_api.security.service.ScopedQueryService scopedQueryService;

    /**
     * Rows visible to the caller: a tenant sees sessions whose NAS is one of its own
     * devices (LAN or VPN address); SYSADMIN without a selected tenant sees all. radacct
     * IPs are inet (migrations) or varchar (dev DB), so both sides are compared as text.
     */
    private static final String VISIBLE = """
            FROM radacct
            WHERE framedipaddress IS NOT NULL
              AND (?::text IS NULL OR split_part(framedipaddress::text, '/', 1) LIKE ?::text)
              AND (?::text IS NULL OR split_part(nasipaddress::text, '/', 1) IN (
                    SELECT split_part(btrim(a.addr), '/', 1)
                      FROM network_device nd
                      CROSS JOIN LATERAL (VALUES (nd.ip_address), (nd.vpn_ip)) AS a(addr)
                     WHERE a.addr IS NOT NULL AND nd.company_id = ?::text))
            """;

    @GetMapping("/ip-mappings")
    @Operation(summary = "List active IP-to-subscriber bindings from RADIUS and PPPoE sessions")
    public ResponseEntity<ApiResponse<Page<IpMappingResponse>>> getIpMappings(
            @RequestParam(required = false) String serviceType,
            @RequestParam(required = false) String searchIp,
            Pageable pageable) {

        String sql = """
            SELECT
                split_part(framedipaddress::text, '/', 1) AS ip,
                callingstationid AS mac,
                username,
                servicetype AS service,
                calledstationid AS station,
                acctstarttime AS last_seen,
                CASE WHEN acctstoptime IS NULL THEN 'ONLINE' ELSE 'EXPIRED' END AS status
            """ + VISIBLE + """
            ORDER BY acctstarttime DESC
            LIMIT ? OFFSET ?
            """;
        String scope = scopedQueryService.resolveEffectiveCompanyScope(null);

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
                searchPattern, searchPattern, scope, scope,
                pageable.getPageSize(), pageable.getOffset()
        );

        // Same WHERE as the page: the total follows the search and the tenant scope.
        Long totalCount = jdbcTemplate.queryForObject("SELECT count(*) " + VISIBLE, Long.class,
                searchPattern, searchPattern, scope, scope);

        Page<IpMappingResponse> page = new PageImpl<>(items, pageable, totalCount != null ? totalCount : items.size());
        return ResponseFactory.success("IP mappings retrieved successfully", page);
    }

    @GetMapping("/ip-pools")
    @Operation(summary = "List configured IP pools and live utilization stats")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
            description = "IP pools retrieved successfully")
    public ResponseEntity<com.ikonex.ibs_api.common.response.ApiResponse<List<IpPoolResponse>>> getIpPools() {
        return ResponseFactory.success("IP pools retrieved successfully", ipPoolService.listAllPoolsAsDto());
    }
}
