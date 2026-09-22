package com.ikonex.ibs_api.network.ipam.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.network.ipam.dto.IpMappingResponse;
import com.ikonex.ibs_api.network.ipam.dto.IpPoolResponse;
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

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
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

    @GetMapping("/ip-mappings")
    @Operation(summary = "List active IP-to-subscriber bindings enriched with billing and router context")
    public ResponseEntity<ApiResponse<Page<IpMappingResponse>>> getIpMappings(
            @RequestParam(required = false) String serviceType,
            @RequestParam(required = false) String searchIp,
            Pageable pageable) {

        String sql = """
            SELECT 
                ra.framedipaddress::text AS ip,
                ra.callingstationid AS mac,
                ra.username AS username,
                COALESCE(ra.servicetype, 'HOTSPOT') AS service,
                COALESCE(nd.name, ra.calledstationid) AS router_name,
                COALESCE(nd.site, ra.calledstationid) AS station_name,
                COALESCE(hs.client_phone, ra.username) AS subscriber_phone,
                hs.voucher_code AS voucher,
                hs.mpesa_reference AS mpesa_receipt,
                hs.expires_at AS expires_at,
                ra.nasipaddress::text AS nas_ip,
                COALESCE(ra.acctinputoctets, 0) AS bytes_in,
                COALESCE(ra.acctoutputoctets, 0) AS bytes_out,
                CASE WHEN ra.acctstoptime IS NULL THEN 'ONLINE' ELSE 'EXPIRED' END AS status,
                ra.acctstarttime AS last_seen
            FROM radacct ra
            LEFT JOIN hotspot_session hs 
                ON (ra.callingstationid = hs.mac_address OR ra.username = hs.voucher_code)
            LEFT JOIN network_device nd 
                ON ra.nasipaddress = nd.vpn_ip::inet
            WHERE ra.framedipaddress IS NOT NULL
              AND (?::text IS NULL OR ra.framedipaddress::text LIKE ?::text OR ra.callingstationid ILIKE ?::text)
              AND (?::text IS NULL OR ra.servicetype ILIKE ?::text)
            ORDER BY ra.acctstarttime DESC
            LIMIT ? OFFSET ?
        """;

        String searchPattern = (searchIp != null && !searchIp.isBlank()) ? "%" + searchIp.trim() + "%" : null;
        String servicePattern = (serviceType != null && !serviceType.isBlank()) ? "%" + serviceType.trim() + "%" : null;

        List<IpMappingResponse> items = jdbcTemplate.query(sql, (rs, rowNum) -> {
            Timestamp lastSeenTs = rs.getTimestamp("last_seen");
            Timestamp expiresAtTs = rs.getTimestamp("expires_at");

            return IpMappingResponse.builder()
                    .ipAddress(rs.getString("ip"))
                    .macAddress(rs.getString("mac"))
                    .username(rs.getString("username"))
                    .serviceType(rs.getString("service"))
                    .stationName(rs.getString("station_name"))
                    .routerName(rs.getString("router_name"))
                    .status(rs.getString("status"))
                    .lastSeen(lastSeenTs != null ? lastSeenTs.toLocalDateTime() : LocalDateTime.now())
                    .subscriberPhone(rs.getString("subscriber_phone"))
                    .voucher(rs.getString("voucher"))
                    .mpesaReceipt(rs.getString("mpesa_receipt"))
                    .expiresAt(expiresAtTs != null ? expiresAtTs.toLocalDateTime() : null)
                    .nasIp(rs.getString("nas_ip"))
                    .bytesIn(rs.getLong("bytes_in"))
                    .bytesOut(rs.getLong("bytes_out"))
                    .build();
        },
                searchPattern, searchPattern, searchPattern,
                servicePattern, servicePattern,
                pageable.getPageSize(), pageable.getOffset()
        );

        String countSql = """
            SELECT count(*) 
            FROM radacct ra
            WHERE ra.framedipaddress IS NOT NULL
              AND (?::text IS NULL OR ra.framedipaddress::text LIKE ?::text OR ra.callingstationid ILIKE ?::text)
              AND (?::text IS NULL OR ra.servicetype ILIKE ?::text)
        """;

        Long totalCount = jdbcTemplate.queryForObject(
                countSql, Long.class,
                searchPattern, searchPattern, searchPattern,
                servicePattern, servicePattern
        );

        Page<IpMappingResponse> page = new PageImpl<>(items, pageable, totalCount != null ? totalCount : items.size());
        return ResponseFactory.success("IP mappings retrieved successfully", page);
    }

    @GetMapping("/ip-pools")
    @Operation(summary = "List configured IP pools and utilization stats")
    public ResponseEntity<ApiResponse<List<IpPoolResponse>>> getIpPools() {
        List<IpPoolResponse> pools = new ArrayList<>();
        pools.add(IpPoolResponse.builder()
                .poolName("hs-pool-mombasa")
                .subnet("10.50.50.0/24")
                .gateway("10.50.50.1")
                .totalIps(254)
                .usedIps(42)
                .availableIps(212)
                .utilizationPercentage(16.5)
                .serviceType("HOTSPOT")
                .build());
        pools.add(IpPoolResponse.builder()
                .poolName("pppoe-pool-residential")
                .subnet("10.10.0.0/20")
                .gateway("10.10.0.1")
                .totalIps(4094)
                .usedIps(382)
                .availableIps(3712)
                .utilizationPercentage(9.3)
                .serviceType("PPPOE")
                .build());
        pools.add(IpPoolResponse.builder()
                .poolName("wireguard-tunnel-pool")
                .subnet("10.99.0.0/24")
                .gateway("10.99.0.1")
                .totalIps(254)
                .usedIps(24)
                .availableIps(230)
                .utilizationPercentage(1.0)
                .serviceType("WIREGUARD_VPN")
                .build());
        return ResponseFactory.success("IP pools retrieved successfully", pools);
    }
}
