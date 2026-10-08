package com.ikonex.ibs_api.network.ipam.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.ipam.dto.IpMappingResponse;
import com.ikonex.ibs_api.network.ipam.dto.IpPoolResponse;
import com.ikonex.ibs_api.network.ipam.service.NetworkIpPoolService;
import com.ikonex.ibs_api.radius.RadacctByteMath;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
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
@RequiresPermission(menu = "NETWORK")
public class IpMappingController {

    private final JdbcTemplate jdbcTemplate;
    private final NetworkIpPoolService ipPoolService;
    private final ScopedQueryService scopedQueryService;

    /**
     * RADIUS accounting rows joined to who they belong to. A radacct row is tied to
     * the hotspot session whose voucher code is its username, else to the latest
     * session for that MAC that started before it; PPPoE rows to their account.
     * The router is the NAS (radacct.nasipaddress) resolved against network_device.
     * radacct IPs are inet (migrations) or varchar (dev DB); the inet-only host()
     * function fails on varchar, so addresses are split_part(CAST(col AS varchar), '/', 1).
     */
    private static final String MAPPINGS_FROM = """
            FROM radacct ra
            LEFT JOIN LATERAL (
                SELECT hs.id, hs.voucher_code, hs.payer_phone, hs.client_phone, hs.mpesa_reference,
                       hs.package_name, hs.expires_at, hs.company_id
                FROM hotspot_session hs
                WHERE hs.voucher_code = ra.username
                   OR UPPER(hs.mac_address) = UPPER(ra.username)
                   OR UPPER(hs.mac_address) = UPPER(ra.callingstationid)
                ORDER BY CASE WHEN hs.voucher_code = ra.username THEN 0 ELSE 1 END,
                         CASE WHEN hs.started_at <= ra.acctstarttime THEN 0 ELSE 1 END,
                         hs.started_at DESC NULLS LAST
                LIMIT 1
            ) hs ON TRUE
            LEFT JOIN pppoe_accounts pa ON pa.username = ra.username
            LEFT JOIN customers c ON c.customer_id = pa.customer_id
            LEFT JOIN LATERAL (
                SELECT nd.name, nd.site, nd.company_id
                FROM network_device nd
                WHERE nd.ip_address = split_part(CAST(ra.nasipaddress AS varchar), '/', 1) OR nd.vpn_ip = split_part(CAST(ra.nasipaddress AS varchar), '/', 1)
                ORDER BY nd.active DESC, nd.id DESC
                LIMIT 1
            ) nd ON TRUE
            WHERE ra.framedipaddress IS NOT NULL
              -- Current bindings only. An ended session is not a binding any more, and an open
              -- one the router stopped reporting is kept only while it still belongs to a paid,
              -- unexpired hotspot package or to a PPPoE account heard from in the last day:
              -- that is a customer who lost contact, anything else is a leftover row.
              AND ra.acctstoptime IS NULL
              AND (COALESCE(ra.acctupdatetime, ra.acctstarttime)
                       > LOCALTIMESTAMP - MAKE_INTERVAL(secs => 3 * COALESCE(NULLIF(
                           CASE WHEN COALESCE(ra.acctinterval, 0) <= 0 THEN NULL ELSE ra.acctinterval END,
                           0), 300))
                   OR hs.expires_at > LOCALTIMESTAMP
                   OR (pa.id IS NOT NULL
                       AND COALESCE(ra.acctupdatetime, ra.acctstarttime) > LOCALTIMESTAMP - INTERVAL '24 hours'))
              AND (?::text IS NULL OR split_part(CAST(ra.framedipaddress AS varchar), '/', 1) LIKE ?::text)
              AND (?::text IS NULL OR COALESCE(hs.company_id, pa.company_id, nd.company_id) = ?::text)
            """;

    @GetMapping("/ip-mappings")
    @Operation(summary = "List current IP-to-subscriber bindings from RADIUS accounting, tied to sessions, payments and routers",
            description = "Sessions that are online, or that lost contact while their package or account is still valid. "
                    + "Ended sessions are not returned.")
    public ResponseEntity<ApiResponse<Page<IpMappingResponse>>> getIpMappings(
            @RequestParam(required = false) String serviceType,
            @RequestParam(required = false) String searchIp,
            Pageable pageable) {

        // Company admins see only their tenant; platform admins follow the tenant switcher.
        String companyScope = scopedQueryService.resolveEffectiveCompanyScope(null);
        String searchPattern = (searchIp != null && !searchIp.isBlank()) ? "%" + searchIp.trim() + "%" : null;

        String sql = """
            SELECT
                split_part(CAST(ra.framedipaddress AS varchar), '/', 1) AS ip,
                ra.callingstationid AS mac,
                ra.username,
                CASE WHEN pa.id IS NOT NULL THEN 'PPPOE'
                     WHEN hs.id IS NOT NULL THEN 'HOTSPOT'
                     ELSE COALESCE(ra.servicetype, 'UNKNOWN') END AS service,
                COALESCE(nd.site, ra.calledstationid) AS station,
                nd.name AS router_name,
                COALESCE(ra.acctstoptime, ra.acctupdatetime, ra.acctstarttime) AS last_seen,
                -- ONLINE: router still reporting. LOST: open but missed 3 interim updates —
                -- router/CPE went down without sending a Stop. EXPIRED: ended.
                CASE WHEN ra.acctstoptime IS NOT NULL THEN 'EXPIRED'
                     WHEN COALESCE(ra.acctupdatetime, ra.acctstarttime)
                           > LOCALTIMESTAMP - MAKE_INTERVAL(secs => 3 * COALESCE(NULLIF(
                               CASE WHEN COALESCE(ra.acctinterval, 0) <= 0 THEN NULL ELSE ra.acctinterval END,
                               0), 300)) THEN 'ONLINE'
                     ELSE 'LOST' END AS status,
                split_part(CAST(ra.nasipaddress AS varchar), '/', 1) AS nas_ip,
                COALESCE(hs.payer_phone, hs.client_phone, c.phone_number) AS phone,
                c.full_name AS subscriber_name,
                hs.voucher_code, hs.mpesa_reference, hs.package_name, hs.expires_at, hs.id AS session_id,
                COALESCE(hs.company_id, pa.company_id, nd.company_id) AS company_id,
                %s AS bytes_in,
                %s AS bytes_out
            """.formatted(RadacctByteMath.INPUT_TOTAL_PG.replace("acct", "ra.acct"),
                          RadacctByteMath.OUTPUT_TOTAL_PG.replace("acct", "ra.acct"))
                + MAPPINGS_FROM + """
            ORDER BY ra.acctstoptime IS NULL DESC, COALESCE(ra.acctupdatetime, ra.acctstarttime) DESC
            LIMIT ? OFFSET ?
            """;
        List<IpMappingResponse> items = jdbcTemplate.query(sql, (rs, rowNum) -> IpMappingResponse.builder()
                .ipAddress(rs.getString("ip"))
                .macAddress(rs.getString("mac"))
                .username(rs.getString("username"))
                .serviceType(rs.getString("service"))
                .stationName(rs.getString("station"))
                .routerName(rs.getString("router_name"))
                .nasIp(rs.getString("nas_ip"))
                .status(rs.getString("status"))
                .lastSeen(rs.getTimestamp("last_seen") != null ? rs.getTimestamp("last_seen").toLocalDateTime() : null)
                .subscriberPhone(rs.getString("phone"))
                .subscriberName(rs.getString("subscriber_name"))
                .voucher(rs.getString("voucher_code"))
                .mpesaReceipt(rs.getString("mpesa_reference"))
                .packageName(rs.getString("package_name"))
                .expiresAt(rs.getTimestamp("expires_at") != null ? rs.getTimestamp("expires_at").toLocalDateTime() : null)
                .sessionId(rs.getObject("session_id") != null ? rs.getLong("session_id") : null)
                .companyId(rs.getString("company_id"))
                .bytesIn(rs.getLong("bytes_in"))
                .bytesOut(rs.getLong("bytes_out"))
                .build(),
                searchPattern, searchPattern, companyScope, companyScope,
                pageable.getPageSize(), pageable.getOffset()
        );

        Long totalCount = jdbcTemplate.queryForObject("SELECT COUNT(*) " + MAPPINGS_FROM, Long.class,
                searchPattern, searchPattern, companyScope, companyScope);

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
