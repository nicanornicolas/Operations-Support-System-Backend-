package com.ikonex.ibs_api.networkdiscovery.service;

import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.network.infrastructure.service.RouterNamingService;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Passive CPE (end-user router) correlation & naming engine (ADR-03).
 *
 * Binds the calling-station MAC of active RADIUS sessions to the authenticated
 * PPPoE account and its serving NAS:
 *
 *     radacct.username → pppoe_accounts → network_device (NAS)
 *
 * and catalogs the downstream router as {@code CPE-<NAS-NAME>-<LETTER>} with
 * {@code router_role='CPE'}. This replaces the old ARP-based flooding: no
 * low-level probing, no TCP 8728 attempts — memory-safe on edge NASes.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CpeCorrelationNamingService {

    private static final String ACTIVE_SESSIONS_SQL =
            "SELECT r.callingstationid AS cpe_mac, " +
            "       r.username          AS pppoe_user, " +
            "       r.framedipaddress   AS cpe_ip, " +
            "       p.customer_id       AS bound_customer_id, " +
            "       p.network_device_id AS nas_id, " +
            "       nd.name             AS nas_name, " +
            "       nd.company_id       AS nas_company_id " +
            "FROM radacct r " +
            "JOIN pppoe_accounts p ON r.username = p.username " +
            "LEFT JOIN network_device nd ON p.network_device_id = nd.id " +
            "WHERE r.acctstoptime IS NULL " +
            "  AND r.callingstationid IS NOT NULL " +
            "  AND r.callingstationid <> ''";

    private final NetworkRouterRepository routerRepository;
    private final RouterNamingService routerNamingService;
    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    @Scheduled(fixedDelay = 120000)
    public void correlateAndNameCpeDevices() {
        // NOTE: intentionally NOT @Transactional - each upsert commits on its own
        // row (JpaRepository.save autocommits) so one bad row cannot roll back the
        // whole sweep or hold a pooled connection for the full run.
        List<Map<String, Object>> sessions;
        try {
            sessions = jdbcTemplate.queryForList(ACTIVE_SESSIONS_SQL);
        } catch (Exception e) {
            log.error("[CPE] radacct/pppoe correlation query failed: {}", e.getMessage(), e);
            return;
        }

        Set<String> handled = new HashSet<>();
        // each CPE is filed under the company of the MikroTik that serves it
        tenantRunner.forEachByCompany("job:cpe-correlation", sessions,
                session -> toString(session.get("nas_company_id")), session -> {
            String rawMac = toString(session.get("cpe_mac"));
            String cpeMac = normalizeMac(rawMac);
            if (cpeMac == null || !handled.add(cpeMac)) {
                return;
            }
            try {
                upsertCpe(session, cpeMac);
            } catch (Exception e) {
                log.warn("[CPE] Failed to upsert CPE {}: {}", cpeMac, e.getMessage());
            }
        });
    }

    protected void upsertCpe(Map<String, Object> session, String cpeMac) {
        String pppoeUser = toString(session.get("pppoe_user"));
        String cpeIp = toString(session.get("cpe_ip"));
        Long nasId = toLong(session.get("nas_id"));
        String nasName = toString(session.get("nas_name"));
        // Terminating NAS company is the canonical tenant boundary for this
        // physical link — the CPE row inherits it (Track 2 P1).
        String nasCompanyId = toString(session.get("nas_company_id"));

        if (nasId == null || nasName == null || nasName.isBlank()) {
            log.warn("[CPE] Skipping {}: no serving NAS for PPPoE user {}", cpeMac, pppoeUser);
            return;
        }

        NetworkRouter existing = routerRepository.findByCpeMacAddress(cpeMac)
                // Reconcile with ARP-discovered rows (keyed by mac_address) so
                // one physical CPE never ends up with two network_routers rows.
                .orElseGet(() -> routerRepository.findByMacAddress(cpeMac).orElse(null));
        if (existing != null) {
            if (existing.getCpeMacAddress() == null) {
                existing.setCpeMacAddress(cpeMac);
            }
            if (nasCompanyId != null && existing.getCompanyId() == null) {
                existing.setCompanyId(nasCompanyId);
            }
            existing.setManagementIp(cpeIp);
            existing.setNodeStatus("ONLINE");
            existing.setLastDiscoveredAt(LocalDateTime.now());
            if ("UNREGISTERED".equalsIgnoreCase(existing.getName()) || existing.getName() == null || existing.getName().isBlank()) {
                existing.setName(nextCpeName(nasId, nasName));
            }
            routerRepository.save(existing);
            return;
        }

        NetworkRouter cpe = NetworkRouter.builder()
                .name(nextCpeName(nasId, nasName))
                .ipAddress(cpeIp != null ? cpeIp : cpeMac)
                .cpeMacAddress(cpeMac)
                .parentMikrotikId(nasId)
                .connectionType("PPPOE_PASSTHROUGH")
                .routerRole("CPE")
                .routerType("UNKNOWN")
                .companyId(nasCompanyId)
                .boundPppoeUsername(pppoeUser)
                .boundCustomerId(parseUuid(session.get("bound_customer_id")))
                .model("TENDA")
                .managementIp(cpeIp)
                .nodeStatus("ONLINE")
                .autoDiscovered(true)
                .discoveryStatus("CORRELATED")
                .dateAdded(LocalDateTime.now())
                .lastDiscoveredAt(LocalDateTime.now())
                .notes("Correlated via PPPoE account: " + pppoeUser)
                .build();

        routerRepository.save(cpe);
        log.info("[CPE] Cataloged new CPE {} (MAC: {}, PPPoE: {}, NAS: {})",
                cpe.getName(), cpeMac, pppoeUser, nasName);
    }

    private String nextCpeName(Long nasId, String nasName) {
        List<NetworkRouter> siblings = routerRepository.findByParentMikrotikIdAndRouterRole(nasId, "CPE");
        return routerNamingService.generateCpeAssetCode(nasName, siblings);
    }

    private String normalizeMac(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            // Single source of truth - matches TvProvisioningService +
            // CustomerDeviceService hardening (strips -, ., : and validates).
            String normalized = MacUtils.normalize(value);
            return normalized.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}") ? normalized : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private UUID parseUuid(Object value) {
        String text = toString(value);
        if (text == null || text.isBlank()) return null;
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        String text = toString(value);
        if (text == null || text.isBlank()) return null;
        try {
            return (long) Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String toString(Object value) {
        if (value == null) return null;
        String text = value.toString();
        return text.isBlank() ? null : text.trim();
    }
}