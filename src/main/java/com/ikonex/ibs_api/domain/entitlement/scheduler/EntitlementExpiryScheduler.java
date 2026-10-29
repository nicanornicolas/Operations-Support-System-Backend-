package com.ikonex.ibs_api.domain.entitlement.scheduler;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.radius.coa.CoaResult;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Entitlement lifecycle sweeper (finding F5).
 *
 * Flips ACTIVE entitlements whose {@code expires_at} has passed to EXPIRED,
 * issues an RFC 5176 CoA disconnect to the serving NAS, and revokes the MAC's
 * FreeRADIUS radcheck/radreply rows so a lapsed TV/MAB session cannot rejoin.
 *
 * The sweep runs once per company, each in its own transaction. A transaction-scoped
 * PostgreSQL advisory lock per company guards concurrent sweeps across app replicas
 * and is released at commit, so one company never waits for another. The live hotspot path keeps its own session/Expiration expiry
 * (same package validity source), so session expiry and entitlement expiry
 * stay in lockstep.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EntitlementExpiryScheduler {

    private static final int SWEEP_LOCK_KEY = 2026091701;

    private final ServiceEntitlementRepository entitlementRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final RadiusCoaService radiusCoaService;
    private final com.ikonex.ibs_api.networkdevice.service.HotspotSessionService hotspotSessionService;
    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;
    private final TransactionTemplate transactionTemplate;

    @Scheduled(fixedDelay = 60000)
    public void sweepExpiredEntitlements() {
        // the transaction starts inside the company binding, so its connection carries that company
        tenantRunner.forEachTenant("job:entitlement-expiry", company -> transactionTemplate
                .executeWithoutResult(status -> sweepExpiredEntitlements(company.getId())));
    }

    private void sweepExpiredEntitlements(UUID tenantId) {
        Boolean lockAcquired = jdbcTemplate.queryForObject(
                "SELECT pg_try_advisory_xact_lock(?, hashtext(?))", Boolean.class, SWEEP_LOCK_KEY, tenantId.toString());
        if (!Boolean.TRUE.equals(lockAcquired)) {
            return;
        }

        // Entitlements are EAT-stamped (BusinessTime.nowEat()); evaluate the
        // cutoff with the same clock so revocation is not skewed by the
        // app server's local timezone.
        List<ServiceEntitlement> expired = entitlementRepository
                .findByStatusAndExpiresAtBeforeAndCompanyId(EntitlementStatus.ACTIVE, BusinessTime.nowEat(), tenantId);

        for (ServiceEntitlement entitlement : expired) {
            try {
                revokeEntitlement(entitlement);
            } catch (Exception e) {
                log.error("[ENT-EXPIRY] Failed to revoke entitlement {}: {}",
                        entitlement.getEntitlementCode(), e.getMessage(), e);
            }
        }
    }

    private void revokeEntitlement(ServiceEntitlement entitlement) {
        String mac = entitlement.getMacAddress();

        // RADIUS logins are keyed by MAC and shared by TV and hotspot MAC login. While another
        // entitlement of this MAC still grants access, its login must stay. The expiring row
        // itself is excluded: counting it (it is still ACTIVE here) made every expiry skip,
        // so no TV was ever disconnected when its time ran out (seen 22 Oct 2026).
        LocalDateTime now = BusinessTime.nowEat();
        if (mac != null && !mac.isBlank() && entitlementRepository.countByMacAddressAndStatusAndIdNotAndExpiresAtAfter(
                mac, EntitlementStatus.ACTIVE, entitlement.getId(), now) > 0) {
            entitlement.setStatus(EntitlementStatus.EXPIRED);
            entitlementRepository.save(entitlement);
            log.info("[ENT-EXPIRY] Expired entitlement {}; MAC {} keeps its login for a newer entitlement",
                    entitlement.getEntitlementCode(), mac);
            return;
        }

        entitlement.setStatus(EntitlementStatus.EXPIRED);
        entitlementRepository.save(entitlement);
        log.info("[ENT-EXPIRY] Expired entitlement {} for MAC {}", entitlement.getEntitlementCode(), mac);

        if (mac == null || mac.isBlank()) {
            return;
        }
        // A running hotspot package on the same device logs in with the same MAC rows.
        Integer hotspot = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM hotspot_session
                WHERE upper(mac_address) = upper(?) AND session_status = 'ACTIVE' AND expires_at > ?
                """, Integer.class, mac, now);
        if (hotspot != null && hotspot > 0) {
            log.info("[ENT-EXPIRY] MAC {} keeps its login for a running hotspot package", mac);
            return;
        }

        // The login goes first, then the disconnect: the other way round, the router signs the
        // device straight back in by MAC before the rows are gone.
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", mac);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", mac);

        if (entitlement.getRouterId() != null) {
            Optional<NetworkDevice> deviceOpt = networkDeviceRepository.findById(entitlement.getRouterId());
            if (deviceOpt.isPresent()) {
                CoaResult result;
                try {
                    result = radiusCoaService.disconnectSessionByNetworkDevice(mac, deviceOpt.get());
                } catch (Exception e) {
                    result = CoaResult.ERROR;
                }
                // A TV login has no time limit of its own: a session the router did not drop
                // would run on, so it is removed on the router instead.
                if (result != CoaResult.ACK && !hotspotSessionService.removeActiveByMac(entitlement.getRouterId(), mac)) {
                    // Kept ACTIVE so the next sweep tries again; with its login gone the device
                    // cannot sign back in meanwhile.
                    entitlement.setStatus(EntitlementStatus.ACTIVE);
                    entitlementRepository.save(entitlement);
                    log.error("[ENT-EXPIRY] Could not disconnect {} ({}); entitlement {} kept ACTIVE for retry",
                            mac, result, entitlement.getEntitlementCode());
                }
            }
        }
    }
}