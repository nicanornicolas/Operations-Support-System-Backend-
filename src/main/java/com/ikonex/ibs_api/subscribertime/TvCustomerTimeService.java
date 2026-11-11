package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.entity.CustomerDevice;
import com.ikonex.ibs_api.customer.enums.CustomerDeviceStatus;
import com.ikonex.ibs_api.customer.repository.CustomerDeviceRepository;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.entitlement.service.ExpiryCalculator;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.TvCustomerTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * TV customers for customer care: one row per TV with paid access (a TV entitlement), and add
 * time, pause and resume, under the same rules as hotspot sessions ({@link TimeAdjustmentRules}).
 * <p>
 * A TV's access is its entitlement plus its MAC login (RADIUS rows written by
 * TvProvisioningService). The login carries no expiry of its own; the entitlement's expiry
 * sweep removes it. So adding time only moves the entitlement's expiry; pausing removes the
 * login and disconnects the TV; resuming writes the login again.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TvCustomerTimeService {

    private static final String SELECT = """
            SELECT e.id, e.mac_address, e.status, e.starts_at, e.expires_at, e.paused_at,
                   e.paused_remaining_seconds, e.pause_count, e.package_id, e.router_id, e.resume_at, e.deactivated,
                   np.package_name, nd.name AS router_name,
                   COALESCE(c.phone_number, u.phone_number) AS phone,
                   ra.acctstoptime IS NULL AND ra.radacctid IS NOT NULL AS online,
                   split_part(CAST(ra.framedipaddress AS varchar), '/', 1) AS ip_address,
                   ra.acctstarttime, COALESCE(ra.acctstoptime, ra.acctupdatetime, ra.acctstarttime) AS last_seen,
                   ra.acctoutputoctets AS bytes_down, ra.acctinputoctets AS bytes_up
            FROM service_entitlements e
            JOIN companies co ON co.id = e.company_id
            LEFT JOIN net_packages np ON np.idxno = e.package_id
            LEFT JOIN network_device nd ON nd.id = e.router_id
            LEFT JOIN customers c ON c.idxno = e.customer_id
            LEFT JOIN users u ON u.username = c.username
            LEFT JOIN LATERAL (
                SELECT r.radacctid, r.acctstoptime, r.framedipaddress, r.acctstarttime, r.acctupdatetime,
                       r.acctinputoctets, r.acctoutputoctets
                FROM radacct r
                WHERE r.username = e.mac_address
                ORDER BY r.acctstarttime DESC NULLS LAST
                LIMIT 1
            ) ra ON true
            WHERE e.service_type = 'TV'
              AND e.status IN ('ACTIVE', 'SUSPENDED')
              AND (CAST(? AS varchar) IS NULL OR lower(co.code) = lower(CAST(? AS varchar)))
            """;

    private final ServiceEntitlementRepository entitlementRepository;
    private final CustomerDeviceRepository customerDeviceRepository;
    private final NetworkDeviceRepository networkDeviceRepository;
    private final TvProvisioningService tvProvisioningService;
    private final HotspotSessionService hotspotSessionService;
    private final RadiusCoaService radiusCoaService;
    private final ExpiryCalculator expiryCalculator;
    private final RouterScopeGuard scopeGuard;
    private final TimeAdjustmentRules rules;
    private final JdbcTemplate jdbcTemplate;

    /** TVs with running or paused access in the caller's company; paused last, soonest to end first. */
    @Transactional(readOnly = true)
    public List<TvCustomerTime> list() {
        String company = scopeGuard.scopeCompany();
        return jdbcTemplate.query(SELECT + """
                ORDER BY (e.status = 'SUSPENDED'), e.expires_at
                LIMIT 500
                """, this::row, company, company);
    }

    @Transactional(readOnly = true)
    public TvCustomerTime get(UUID entitlementId) {
        String company = scopeGuard.scopeCompany();
        return jdbcTemplate.query(SELECT + " AND e.id = ?", this::row, company, company, entitlementId)
                .stream().findFirst()
                .orElseThrow(() -> new ApiException("TV customer not found", HttpStatus.NOT_FOUND));
    }

    @Transactional
    public TvCustomerTime addTime(UUID entitlementId, Long minutes, String reason) {
        rules.requireReason(reason);
        long add = minutes == null ? 0 : minutes;
        rules.requireMayAdd(add);
        ServiceEntitlement e = require(entitlementId);
        if (e.getStatus() == EntitlementStatus.SUSPENDED) {
            long left = e.getPausedRemainingSeconds() == null ? 0 : e.getPausedRemainingSeconds();
            e.setPausedRemainingSeconds(left + add * 60);
        } else if (e.getStatus() == EntitlementStatus.ACTIVE) {
            LocalDateTime now = BusinessTime.nowEat();
            LocalDateTime base = e.getExpiresAt().isAfter(now) ? e.getExpiresAt() : now;
            // the MAC login has no expiry of its own: moving the entitlement's is enough
            e.setExpiresAt(base.plusMinutes(add));
        } else {
            throw new ApiException("Time can only be added to a TV whose access is running or paused. "
                    + "For one that has ended, sell a new package or redeem a TV voucher.", HttpStatus.CONFLICT);
        }
        entitlementRepository.save(e);
        log.info("[SUBSCRIBER-TIME] +{} min on TV {} ({})", add, e.getMacAddress(), entitlementId);
        return get(entitlementId);
    }

    @Transactional
    public TvCustomerTime pause(UUID entitlementId, String reason) {
        return pause(entitlementId, reason, null);
    }

    /** {@code resumeAt}: when the pause ends by itself (null: a person resumes it). */
    @Transactional
    public TvCustomerTime pause(UUID entitlementId, String reason, OffsetDateTime resumeAt) {
        rules.requireReason(reason);
        OffsetDateTime resumeBy = rules.requireResumeAt(resumeAt);
        ServiceEntitlement e = require(entitlementId);
        requireRunning(e, "paused");
        int used = e.getPauseCount() == null ? 0 : e.getPauseCount();
        rules.requireMayPause(packageHours(e), used);
        e.setPauseCount(used + 1);
        suspend(e, resumeBy, false);
        return get(entitlementId);
    }

    /**
     * Deactivate (owner, 2026-11-11), like PPPoE's: staff block the TV without losing the time
     * left, for a package of any length; Activate (resume) gives it back. Not one of the
     * customer's pauses, no resume time. Admin and management only (controller).
     */
    @Transactional
    public TvCustomerTime deactivate(UUID entitlementId, String reason) {
        rules.requireReason(reason);
        ServiceEntitlement e = require(entitlementId);
        requireRunning(e, "deactivated");
        suspend(e, null, true);
        return get(entitlementId);
    }

    /**
     * Ends the TV's package now, like the hotspot Disconnect: the time left is lost. The end is set
     * to now and the expiry sweep (every minute) removes the login and signs the TV off, with its
     * care for a MAC that another package still uses. Admin and management only (controller).
     */
    @Transactional
    public void endNow(UUID entitlementId, String reason) {
        rules.requireReason(reason);
        ServiceEntitlement e = require(entitlementId);
        if (e.getStatus() == EntitlementStatus.SUSPENDED) {
            // a paused TV has no login: it ends here, there is nothing to sign off
            e.setStatus(EntitlementStatus.EXPIRED);
            e.setPausedAt(null);
            e.setPausedRemainingSeconds(null);
            e.setResumeAt(null);
            e.setDeactivated(false);
            e.setExpiresAt(BusinessTime.nowEat());
            entitlementRepository.save(e);
        } else if (e.getStatus() == EntitlementStatus.ACTIVE) {
            e.setExpiresAt(BusinessTime.nowEat().minusSeconds(1));
            entitlementRepository.save(e);
        } else {
            throw new ApiException("This TV's access has already ended.", HttpStatus.CONFLICT);
        }
        log.info("[SUBSCRIBER-TIME] ended TV {} now ({}): {}", e.getMacAddress(), entitlementId, reason);
    }

    /**
     * Sets when the TV's access started and ends, for mistakes (owner, 2026-11-11, like PPPoE's
     * Correct dates). Company and system administrators only, with a reason; may shorten; records
     * no payment. An end at or before now ends the access, through the expiry sweep.
     */
    @Transactional
    public TvCustomerTime correctDates(UUID entitlementId, OffsetDateTime startsAt, OffsetDateTime endsAt, String reason) {
        if (!TimeAdjustmentRules.isAdministrator()) {
            throw new ApiException("Only a company or system administrator can correct a package's dates.", HttpStatus.FORBIDDEN);
        }
        rules.requireReason(reason);
        TimeAdjustmentRules.Window window = rules.requireCorrectedWindow(startsAt, endsAt);
        ServiceEntitlement e = require(entitlementId);
        if (e.getStatus() == EntitlementStatus.SUSPENDED) {
            throw new ApiException("This TV is paused or deactivated: resume it first, then correct its dates.",
                    HttpStatus.CONFLICT);
        }
        if (e.getStatus() != EntitlementStatus.ACTIVE) {
            throw new ApiException("Only a TV whose access is running can be corrected.", HttpStatus.CONFLICT);
        }
        LocalDateTime fromStart = e.getStartsAt();
        LocalDateTime fromEnd = e.getExpiresAt();
        LocalDateTime now = BusinessTime.nowEat();
        e.setStartsAt(window.start());
        // the MAC login has no expiry of its own: the entitlement's end is the only one
        e.setExpiresAt(window.end().isAfter(now) ? window.end() : now.minusSeconds(1));
        entitlementRepository.save(e);
        log.info("[SUBSCRIBER-TIME] corrected TV {}: {}..{} -> {}..{} ({})", e.getMacAddress(),
                fromStart, fromEnd, window.start(), window.end(), entitlementId);
        return get(entitlementId);
    }

    private static void requireRunning(ServiceEntitlement e, String what) {
        if (e.getStatus() != EntitlementStatus.ACTIVE) {
            throw new ApiException("Only a TV whose access is running can be " + what + ".", HttpStatus.CONFLICT);
        }
    }

    /** Stops the clock, removes the TV's login and signs it off. */
    private void suspend(ServiceEntitlement e, OffsetDateTime resumeAt, boolean deactivated) {
        long remaining = Duration.between(BusinessTime.nowEat(), e.getExpiresAt()).getSeconds();
        if (remaining <= 0) {
            throw new ApiException("This TV has no time left.", HttpStatus.CONFLICT);
        }
        e.setStatus(EntitlementStatus.SUSPENDED);
        e.setPausedAt(OffsetDateTime.now());
        e.setPausedRemainingSeconds(remaining);
        e.setResumeAt(resumeAt);
        e.setDeactivated(deactivated);
        entitlementRepository.save(e);

        String mac = e.getMacAddress();
        customerDeviceRepository.findInBoundCompany(mac).ifPresent(device -> {
            device.setStatus(CustomerDeviceStatus.DISABLED);
            customerDeviceRepository.save(device);
        });
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", mac);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", mac);
        afterCommit(() -> disconnect(e.getRouterId(), mac));
        log.info("[SUBSCRIBER-TIME] {} TV {} with {}s left ({})", deactivated ? "deactivated" : "paused",
                mac, remaining, e.getId());
    }

    @Transactional
    public TvCustomerTime resume(UUID entitlementId) {
        ServiceEntitlement e = require(entitlementId);
        TimeAdjustmentRules.requireMayActivate(e.getDeactivated());
        resumeNow(e);
        return get(entitlementId);
    }

    /**
     * The scheduled resume: a paused TV whose resume time has come, resumed with the time it had
     * left. Called by {@link ScheduledResumeJob} under the TV's company; false when it is no longer
     * paused or not due.
     */
    @Transactional
    public boolean resumeIfDue(UUID entitlementId) {
        return entitlementRepository.findById(entitlementId)
                .filter(e -> e.getServiceType() == ServiceType.TV && e.getStatus() == EntitlementStatus.SUSPENDED
                        && e.getResumeAt() != null && !e.getResumeAt().isAfter(OffsetDateTime.now()))
                .map(e -> {
                    resumeNow(e);
                    return true;
                })
                .orElse(false);
    }

    private void resumeNow(ServiceEntitlement e) {
        UUID entitlementId = e.getId();
        if (e.getStatus() != EntitlementStatus.SUSPENDED) {
            throw new ApiException("This TV is not paused.", HttpStatus.CONFLICT);
        }
        String mac = e.getMacAddress();
        CustomerDevice device = customerDeviceRepository.findInBoundCompany(mac)
                .orElseThrow(() -> new ApiException("This TV has no device record, so its login cannot be restored. "
                        + "Contact support with the TV's MAC address " + mac + ".", HttpStatus.CONFLICT));
        long remaining = e.getPausedRemainingSeconds() == null ? 0 : e.getPausedRemainingSeconds();
        e.setExpiresAt(BusinessTime.nowEat().plusSeconds(remaining));
        e.setStatus(EntitlementStatus.ACTIVE);
        e.setPausedAt(null);
        e.setPausedRemainingSeconds(null);
        e.setResumeAt(null);
        e.setDeactivated(false);
        entitlementRepository.save(e);
        tvProvisioningService.restoreMacLogin(device.getCustomerIdxno(), mac, e.getPackageId(), device.getDeviceName());
        afterCommit(() -> hotspotSessionService.retryMacLogin(e.getRouterId(), mac));
        log.info("[SUBSCRIBER-TIME] resumed TV {} with {}s ({})", mac, remaining, entitlementId);
    }

    /**
     * Corrects the TV address (MAC) a package is tied to, when the wrong device was picked at
     * payment. TVs sign in by their MAC (MAB): the wrong address loses its login and is signed
     * off, and the right one gets the login the package gives. A paused TV gets its device
     * record but no login; resume restores it. Admin and management only (controller).
     */
    @Transactional
    public TvCustomerTime changeDevice(UUID entitlementId, String macInput, String reason) {
        rules.requireReason(reason);
        ServiceEntitlement e = require(entitlementId);
        String newMac;
        try {
            newMac = com.ikonex.ibs_api.common.util.MacUtils.normalize(macInput == null ? "" : macInput.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException("Enter the TV's MAC address like AA:BB:CC:DD:EE:FF.", HttpStatus.BAD_REQUEST);
        }
        String oldMac = e.getMacAddress();
        if (newMac.equalsIgnoreCase(oldMac)) {
            return get(entitlementId);
        }
        if (e.getStatus() != EntitlementStatus.ACTIVE && e.getStatus() != EntitlementStatus.SUSPENDED) {
            throw new ApiException("Only a TV whose access is running or paused can be moved to another address.",
                    HttpStatus.CONFLICT);
        }
        Integer taken = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM service_entitlements
                WHERE upper(mac_address) = upper(?) AND service_type = 'TV' AND status IN ('ACTIVE', 'SUSPENDED') AND id <> ?
                """, Integer.class, newMac, entitlementId);
        if (taken != null && taken > 0) {
            throw new ApiException("Another TV with running or paused access already uses " + newMac + ".",
                    HttpStatus.CONFLICT);
        }
        CustomerDevice wrong = customerDeviceRepository.findInBoundCompany(oldMac)
                .orElseThrow(() -> new ApiException("This TV has no device record, so its login cannot be moved. "
                        + "Contact support with the TV's MAC address " + oldMac + ".", HttpStatus.CONFLICT));

        // the wrong address loses its login and is signed off
        wrong.setStatus(CustomerDeviceStatus.DISABLED);
        customerDeviceRepository.save(wrong);
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", oldMac);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", oldMac);
        afterCommit(() -> disconnect(e.getRouterId(), oldMac));

        e.setMacAddress(newMac);
        entitlementRepository.save(e);
        tvProvisioningService.restoreMacLogin(wrong.getCustomerIdxno(), newMac, e.getPackageId(), wrong.getDeviceName());
        if (e.getStatus() == EntitlementStatus.ACTIVE) {
            afterCommit(() -> hotspotSessionService.retryMacLogin(e.getRouterId(), newMac));
        } else {
            // paused: the device record is there for resume, the login is not
            customerDeviceRepository.findInBoundCompany(newMac).ifPresent(device -> {
                device.setStatus(CustomerDeviceStatus.DISABLED);
                customerDeviceRepository.save(device);
            });
            jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", newMac);
            jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", newMac);
        }
        log.info("[SUBSCRIBER-TIME] TV {} moved from {} to {} ({})", entitlementId, oldMac, newMac, reason);
        return get(entitlementId);
    }

    private ServiceEntitlement require(UUID entitlementId) {
        ServiceEntitlement e = entitlementRepository.findById(entitlementId)
                .filter(x -> x.getServiceType() == ServiceType.TV)
                .orElseThrow(() -> new ApiException("TV customer not found", HttpStatus.NOT_FOUND));
        String company = scopeGuard.scopeCompany();
        if (company != null) {
            String owner = jdbcTemplate.query("SELECT code FROM companies WHERE id = ?",
                    (rs, i) -> rs.getString(1), e.getCompanyId()).stream().findFirst().orElse(null);
            if (!company.equalsIgnoreCase(owner)) {
                // another company's TV is reported as missing, never confirmed
                throw new ApiException("TV customer not found", HttpStatus.NOT_FOUND);
            }
        }
        return e;
    }

    /** Length of the package bought, in hours, as the purchase computed it. */
    private long packageHours(ServiceEntitlement e) {
        if (e.getPackageId() == null) return 0;
        LocalDateTime base = BusinessTime.nowEat();
        return Duration.between(base, expiryCalculator.calculateHotspotExpiryFrom(e.getPackageId(), base)).toHours();
    }

    private void disconnect(Long routerId, String mac) {
        if (routerId == null) return;
        networkDeviceRepository.findById(routerId).ifPresent(router -> {
            try {
                radiusCoaService.disconnectSessionByNetworkDevice(mac, router);
            } catch (Exception ex) {
                // the login is gone, so the TV cannot sign in again; it drops at its next re-login
                log.warn("[SUBSCRIBER-TIME] could not disconnect paused TV {} on {}: {}", mac, router.getName(), ex.getMessage());
            }
        });
    }

    private static void afterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private TvCustomerTime row(ResultSet rs, int i) throws SQLException {
        boolean paused = "SUSPENDED".equals(rs.getString("status"));
        long packageId = rs.getLong("package_id");
        Long pkg = rs.wasNull() ? null : packageId;
        long hours = 0;
        if (pkg != null) {
            LocalDateTime base = BusinessTime.nowEat();
            hours = Duration.between(base, expiryCalculator.calculateHotspotExpiryFrom(pkg, base)).toHours();
        }
        Timestamp expires = rs.getTimestamp("expires_at");
        long remaining = rs.getLong("paused_remaining_seconds");
        Long pausedRemaining = rs.wasNull() ? null : remaining;
        long router = rs.getLong("router_id");
        Long routerId = rs.wasNull() ? null : router;
        return new TvCustomerTime(
                (UUID) rs.getObject("id"),
                rs.getString("phone"),
                rs.getString("mac_address"),
                rs.getString("package_name"),
                routerId,
                rs.getString("router_name"),
                paused ? "PAUSED" : "ACTIVE",
                paused || expires == null ? null : ApiTime.fromEat(expires.toLocalDateTime()),
                paused ? pausedRemaining : null,
                rs.getObject("paused_at", OffsetDateTime.class) == null ? null
                        : rs.getObject("paused_at", OffsetDateTime.class).toInstant(),
                rs.getInt("pause_count"),
                rules.pausesAllowed(hours),
                rs.getBoolean("online"),
                rs.getString("ip_address"),
                instant(rs.getTimestamp("acctstarttime")),
                instant(rs.getTimestamp("last_seen")),
                nullableLong(rs, "bytes_down"),
                nullableLong(rs, "bytes_up"),
                paused && rs.getObject("resume_at", OffsetDateTime.class) != null
                        ? rs.getObject("resume_at", OffsetDateTime.class).toInstant() : null,
                paused && rs.getBoolean("deactivated"),
                instant(rs.getTimestamp("starts_at")));
    }

    /** radacct times are stored in East Africa Time, like the rest of the session tables. */
    private static java.time.Instant instant(Timestamp t) {
        return t == null ? null : ApiTime.fromEat(t.toLocalDateTime());
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }
}
