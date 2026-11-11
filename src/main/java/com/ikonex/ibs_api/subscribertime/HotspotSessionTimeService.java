package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.subscribertime.SubscriberTimeDtos.HotspotSessionTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Add time to, pause and resume one hotspot session, by a person at the customer care desk.
 * The billing record (hotspot_session) and RADIUS change in the same transaction.
 * <p>
 * A session that is online keeps the time limit the router was given at login. After time
 * is added, the router drops it at the old limit and the device signs back in by itself
 * (MAC login) with the new one.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HotspotSessionTimeService {

    private final HotspotSessionRepository sessionRepository;
    private final HotspotSessionService sessionService;
    private final RouterScopeGuard scopeGuard;
    private final TimeAdjustmentRules rules;
    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public HotspotSessionTime addTime(Long sessionId, Long minutes, String reason) {
        rules.requireReason(reason);
        long add = minutes == null ? 0 : minutes;
        rules.requireMayAdd(add);
        HotspotSession session = require(sessionId);

        if ("PAUSED".equals(session.getSessionStatus())) {
            long left = session.getPausedRemainingSeconds() == null ? 0 : session.getPausedRemainingSeconds();
            session.setPausedRemainingSeconds(left + add * 60);
            sessionRepository.save(session);
        } else if ("ACTIVE".equals(session.getSessionStatus()) && session.getExpiresAt() != null) {
            LocalDateTime now = BusinessTime.nowEat();
            LocalDateTime base = session.getExpiresAt().isAfter(now) ? session.getExpiresAt() : now;
            session.setExpiresAt(base.plusMinutes(add));
            sessionRepository.save(session);
            sessionService.resyncRadius(session);
        } else {
            throw new ApiException("Time can only be added to a session that is active or paused. "
                    + "For one that has ended, issue a compensation voucher.", HttpStatus.CONFLICT);
        }
        log.info("[SUBSCRIBER-TIME] +{} min on hotspot session {} ({})", add, sessionId, session.getCompanyId());
        return toDto(session);
    }

    @Transactional
    public HotspotSessionTime pause(Long sessionId, String reason) {
        return pause(sessionId, reason, null);
    }

    /** {@code resumeAt}: when the pause ends by itself (null: a person resumes it). */
    @Transactional
    public HotspotSessionTime pause(Long sessionId, String reason, OffsetDateTime resumeAt) {
        rules.requireReason(reason);
        OffsetDateTime resumeBy = rules.requireResumeAt(resumeAt);
        HotspotSession session = require(sessionId);
        requireRunning(session, "paused");
        int used = session.getPauseCount() == null ? 0 : session.getPauseCount();
        rules.requireMayPause(packageHours(session), used);
        session.setPauseCount(used + 1);
        suspend(session, resumeBy, false);
        log.info("[SUBSCRIBER-TIME] paused hotspot session {} with {}s left ({})", sessionId,
                session.getPausedRemainingSeconds(), session.getCompanyId());
        return toDto(session);
    }

    /**
     * Deactivate (owner, 2026-11-11), like PPPoE's: staff block the customer without losing the
     * time left, for a package of any length, and Activate (resume) gives it back. It does not
     * count as one of the customer's pauses and has no resume time. Admin and management only
     * (controller).
     */
    @Transactional
    public HotspotSessionTime deactivate(Long sessionId, String reason) {
        rules.requireReason(reason);
        HotspotSession session = require(sessionId);
        requireRunning(session, "deactivated");
        suspend(session, null, true);
        log.info("[SUBSCRIBER-TIME] deactivated hotspot session {} with {}s left ({})", sessionId,
                session.getPausedRemainingSeconds(), session.getCompanyId());
        return toDto(session);
    }

    private void requireRunning(HotspotSession session, String what) {
        if (!"ACTIVE".equals(session.getSessionStatus()) || session.getExpiresAt() == null) {
            throw new ApiException("Only an active session can be " + what + ".", HttpStatus.CONFLICT);
        }
    }

    /**
     * Stops the clock and signs the device off. A purchase still waiting for its first sign-in
     * keeps its whole package: its expiry is only the sign-in deadline, so counting from it would
     * give back at most 3 hours of a longer package.
     */
    private void suspend(HotspotSession session, OffsetDateTime resumeAt, boolean deactivated) {
        long remaining;
        if (Boolean.TRUE.equals(session.getAwaitsFirstSignIn())) {
            remaining = HotspotSessionService.packageSeconds(session);
            session.setAwaitsFirstSignIn(false);
        } else {
            remaining = Duration.between(BusinessTime.nowEat(), session.getExpiresAt()).getSeconds();
        }
        if (remaining <= 0) {
            throw new ApiException("This session has no time left.", HttpStatus.CONFLICT);
        }
        session.setSessionStatus("PAUSED");
        session.setPausedAt(OffsetDateTime.now());
        session.setPausedRemainingSeconds(remaining);
        session.setResumeAt(resumeAt);
        session.setDeactivated(deactivated);
        sessionRepository.save(session);
        sessionService.cutOff(session);
    }

    /**
     * Sets when an active purchase started and ends, for mistakes such as a wrong start or too
     * much time given (owner, 2026-11-11, like PPPoE's Correct dates). Company and system
     * administrators only, with a reason. It can shorten as well as lengthen and records no
     * payment. An end at or before now ends the purchase now, as the expiry job would.
     */
    @Transactional
    public HotspotSessionTime correctDates(Long sessionId, OffsetDateTime startsAt, OffsetDateTime endsAt, String reason) {
        if (!TimeAdjustmentRules.isAdministrator()) {
            throw new ApiException("Only a company or system administrator can correct a package's dates.", HttpStatus.FORBIDDEN);
        }
        rules.requireReason(reason);
        TimeAdjustmentRules.Window window = rules.requireCorrectedWindow(startsAt, endsAt);
        HotspotSession session = require(sessionId);
        if ("PAUSED".equals(session.getSessionStatus())) {
            throw new ApiException("This package is paused or deactivated: resume it first, then correct its dates.",
                    HttpStatus.CONFLICT);
        }
        if (!"ACTIVE".equals(session.getSessionStatus())) {
            throw new ApiException("Only an active package can be corrected. For one that has ended, issue a "
                    + "compensation voucher.", HttpStatus.CONFLICT);
        }
        LocalDateTime fromStart = session.getStartedAt();
        LocalDateTime fromEnd = session.getExpiresAt();
        LocalDateTime now = BusinessTime.nowEat();
        session.setStartedAt(window.start());
        session.setExpiresAt(window.end());
        // dates set by hand are the package's dates: no first sign-in moves them any more
        session.setAwaitsFirstSignIn(false);
        if (window.end().isAfter(now)) {
            sessionRepository.save(session);
            sessionService.resyncRadius(session);
        } else {
            sessionService.expireSession(session, now);
        }
        log.info("[SUBSCRIBER-TIME] corrected hotspot session {}: {}..{} -> {}..{} ({})", sessionId,
                fromStart, fromEnd, window.start(), window.end(), session.getCompanyId());
        return toDto(session);
    }

    /**
     * Corrects the device a purchase is tied to, or removes it ({@code macAddress} blank): for a
     * customer who paid from the wrong device or picked the wrong one. Any address, whatever phone
     * paid. Admin and management only (controller).
     */
    @Transactional
    public HotspotSessionTime changeDevice(Long sessionId, String macAddress, String reason) {
        rules.requireReason(reason);
        HotspotSession session = require(sessionId);
        String status = session.getSessionStatus() == null ? "" : session.getSessionStatus();
        if (!"ACTIVE".equals(status) && !"PAUSED".equals(status)) {
            throw new ApiException("Only a running or paused package can be moved to another device.", HttpStatus.CONFLICT);
        }
        String mac = null;
        if (macAddress != null && !macAddress.isBlank()) {
            try {
                mac = com.ikonex.ibs_api.common.util.MacUtils.normalize(macAddress.trim());
            } catch (IllegalArgumentException ex) {
                throw new ApiException("Enter the device's MAC address like AA:BB:CC:DD:EE:FF.", HttpStatus.BAD_REQUEST);
            }
        }
        sessionService.correctDevice(session, mac);
        return toDto(session);
    }

    @Transactional
    public HotspotSessionTime resume(Long sessionId) {
        HotspotSession session = require(sessionId);
        TimeAdjustmentRules.requireMayActivate(session.getDeactivated());
        return resumeNow(session);
    }

    /**
     * The scheduled resume: a paused session whose resume time has come, resumed with the time
     * it had left. Called by {@link ScheduledResumeJob} under the session's company; false when it
     * is no longer paused or not due.
     */
    @Transactional
    public boolean resumeIfDue(Long sessionId) {
        return sessionRepository.findById(sessionId)
                .filter(session -> "PAUSED".equals(session.getSessionStatus()) && session.getResumeAt() != null
                        && !session.getResumeAt().isAfter(OffsetDateTime.now()))
                .map(session -> {
                    resumeNow(session);
                    return true;
                })
                .orElse(false);
    }

    private HotspotSessionTime resumeNow(HotspotSession session) {
        Long sessionId = session.getId();
        if (!"PAUSED".equals(session.getSessionStatus())) {
            throw new ApiException("This session is not paused.", HttpStatus.CONFLICT);
        }
        long remaining = session.getPausedRemainingSeconds() == null ? 0 : session.getPausedRemainingSeconds();
        session.setExpiresAt(BusinessTime.nowEat().plusSeconds(remaining));
        session.setSessionStatus("ACTIVE");
        session.setEndedAt(null);
        session.setPausedAt(null);
        session.setPausedRemainingSeconds(null);
        session.setResumeAt(null);
        session.setDeactivated(false);
        sessionRepository.save(session);
        // RADIUS rows are back; the device signs in by itself (MAC login) the next time it connects.
        sessionService.resyncRadius(session);
        log.info("[SUBSCRIBER-TIME] resumed hotspot session {} with {}s ({})", sessionId, remaining, session.getCompanyId());
        return toDto(session);
    }

    /** Paused sessions in the caller's company, newest pause first. */
    @Transactional(readOnly = true)
    public List<HotspotSessionTime> listPaused() {
        String company = scopeGuard.scopeCompany();
        List<Long> ids = jdbcTemplate.queryForList("""
                SELECT id FROM hotspot_session
                WHERE session_status = 'PAUSED'
                  AND (CAST(? AS varchar) IS NULL OR lower(company_id) = lower(CAST(? AS varchar)))
                ORDER BY paused_at DESC NULLS LAST
                LIMIT 200
                """, Long.class, company, company);
        return sessionRepository.findAllById(ids).stream()
                .sorted((a, b) -> Integer.compare(ids.indexOf(a.getId()), ids.indexOf(b.getId())))
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public HotspotSessionTime get(Long sessionId) {
        return toDto(require(sessionId));
    }

    private HotspotSession require(Long sessionId) {
        HotspotSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ApiException("Session not found", HttpStatus.NOT_FOUND));
        String company = scopeGuard.scopeCompany();
        if (company != null && !company.equalsIgnoreCase(session.getCompanyId())) {
            // another company's session is reported as missing, never confirmed
            throw new ApiException("Session not found", HttpStatus.NOT_FOUND);
        }
        return session;
    }

    /** Length of the package the session was bought with, in hours. */
    private long packageHours(HotspotSession session) {
        if (session.getDurationHours() != null && session.getDurationHours() > 0) {
            return session.getDurationHours();
        }
        if (session.getStartedAt() != null && session.getExpiresAt() != null) {
            return Duration.between(session.getStartedAt(), session.getExpiresAt()).toHours();
        }
        return 0;
    }

    private HotspotSessionTime toDto(HotspotSession s) {
        boolean paused = "PAUSED".equals(s.getSessionStatus());
        String phone = s.getPayerPhone() != null && !s.getPayerPhone().isBlank() ? s.getPayerPhone() : s.getClientPhone();
        return new HotspotSessionTime(
                s.getId(), s.getVoucherCode(), phone, s.getPackageName(), s.getSessionStatus(),
                paused || s.getExpiresAt() == null ? null : ApiTime.fromEat(s.getExpiresAt()),
                paused ? s.getPausedRemainingSeconds() : null,
                s.getPausedAt() == null ? null : s.getPausedAt().toInstant(),
                s.getPauseCount() == null ? 0 : s.getPauseCount(),
                rules.pausesAllowed(packageHours(s)),
                paused && s.getResumeAt() != null ? s.getResumeAt().toInstant() : null,
                paused && Boolean.TRUE.equals(s.getDeactivated()),
                s.getStartedAt() == null ? null : ApiTime.fromEat(s.getStartedAt()));
    }
}
