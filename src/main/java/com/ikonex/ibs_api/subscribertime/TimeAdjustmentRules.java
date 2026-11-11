package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Owner's rules for adding time to, or pausing, one customer's session (2026-10-08).
 * <ul>
 *   <li>System administrator, company administrator (01), management (02) and staff (03) may
 *       add time and pause. Investors and customers may not (enforced on the controller).</li>
 *   <li>Adding a large amount in one go needs a company or system administrator.</li>
 *   <li>Only packages longer than one day can be paused: up to 3 times for a package shorter
 *       than a month (weekly), up to 5 times for a month or longer.</li>
 *   <li>A pause is ended by a person.</li>
 * </ul>
 */
@Component
public class TimeAdjustmentRules {

    private static final Set<String> ADMIN_ROLES = Set.of("SYSADMIN", "ADMIN", "01");

    /** Largest amount staff and management may add in one action; more needs an administrator. */
    @Value("${subscriber-time.add.staff-max-minutes:${SUBSCRIBER_TIME_STAFF_MAX_MINUTES:1440}}")
    private long staffMaxMinutes = 1440;

    /** Largest amount anyone may add in one action (31 days): a guard against a typing mistake. */
    @Value("${subscriber-time.add.max-minutes:44640}")
    private long maxMinutes = 44_640;

    @Value("${subscriber-time.pause.weekly-max:3}")
    private int weeklyMaxPauses = 3;

    @Value("${subscriber-time.pause.monthly-max:5}")
    private int monthlyMaxPauses = 5;

    /** The furthest ahead a pause's resume time may be set. */
    @Value("${subscriber-time.pause.max-days:90}")
    private int maxPauseDays = 90;

    public String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new ApiException("Give a reason for this change.", HttpStatus.BAD_REQUEST);
        }
        String trimmed = reason.trim();
        return trimmed.length() > 300 ? trimmed.substring(0, 300) : trimmed;
    }

    public void requireMayAdd(long minutes) {
        if (minutes <= 0) {
            throw new ApiException("The time to add must be more than zero.", HttpStatus.BAD_REQUEST);
        }
        if (minutes > maxMinutes) {
            throw new ApiException("At most " + describe(maxMinutes) + " can be added at once.", HttpStatus.BAD_REQUEST);
        }
        if (minutes > staffMaxMinutes && !isAdministrator()) {
            throw new ApiException("Adding more than " + describe(staffMaxMinutes)
                    + " needs a company or system administrator.", HttpStatus.FORBIDDEN);
        }
    }

    /** How many times a package of this length may be paused; 0 when it cannot be paused at all. */
    public int pausesAllowed(long packageHours) {
        if (packageHours <= 24) {
            return 0;
        }
        return packageHours < 30 * 24 ? weeklyMaxPauses : monthlyMaxPauses;
    }

    public void requireMayPause(long packageHours, int pausesUsed) {
        int allowed = pausesAllowed(packageHours);
        if (allowed == 0) {
            throw new ApiException("Only packages longer than one day can be paused.", HttpStatus.CONFLICT);
        }
        if (pausesUsed >= allowed) {
            throw new ApiException("This package has already been paused " + pausesUsed + " times, the most allowed for it.",
                    HttpStatus.CONFLICT);
        }
    }

    /**
     * A pause may name when it ends (owner, 2026-11-10): the subscription is then resumed by itself
     * at that moment, with the time it had left. Null leaves the resume to a person.
     */
    public java.time.OffsetDateTime requireResumeAt(java.time.OffsetDateTime resumeAt) {
        if (resumeAt == null) {
            return null;
        }
        java.time.OffsetDateTime now = java.time.OffsetDateTime.now();
        if (!resumeAt.isAfter(now.plusMinutes(1))) {
            throw new ApiException("The resume time must be in the future.", HttpStatus.BAD_REQUEST);
        }
        if (resumeAt.isAfter(now.plusDays(maxPauseDays))) {
            throw new ApiException("A pause can last at most " + maxPauseDays + " days.", HttpStatus.BAD_REQUEST);
        }
        return resumeAt;
    }

    /** A corrected start and end, as East Africa wall-clock times (how the session tables store them). */
    public record Window(java.time.LocalDateTime start, java.time.LocalDateTime end) {
    }

    /** The furthest ahead a corrected end may be (as for PPPoE dates). */
    static final int MAX_CORRECTED_DAYS_AHEAD = 366;

    /**
     * Checks a corrected start and end for hotspot and TV packages: both given, the start not in
     * the future (a few minutes' slack for a clock that is a little ahead), the end after the
     * start and at most {@value #MAX_CORRECTED_DAYS_AHEAD} days ahead. An end in the past is
     * allowed: it ends the package now.
     */
    public Window requireCorrectedWindow(java.time.OffsetDateTime startsAt, java.time.OffsetDateTime endsAt) {
        if (startsAt == null || endsAt == null) {
            throw new ApiException("Give both the start and the end.", HttpStatus.BAD_REQUEST);
        }
        java.time.LocalDateTime start = startsAt.atZoneSameInstant(com.ikonex.ibs_api.common.util.BusinessTime.EAT_ZONE)
                .toLocalDateTime().withNano(0);
        java.time.LocalDateTime end = endsAt.atZoneSameInstant(com.ikonex.ibs_api.common.util.BusinessTime.EAT_ZONE)
                .toLocalDateTime().withNano(0);
        java.time.LocalDateTime now = com.ikonex.ibs_api.common.util.BusinessTime.nowEat();
        if (start.isAfter(now.plusMinutes(5))) {
            throw new ApiException("The start cannot be in the future.", HttpStatus.BAD_REQUEST);
        }
        if (!end.isAfter(start)) {
            throw new ApiException("The end must be after the start.", HttpStatus.BAD_REQUEST);
        }
        if (end.isAfter(now.plusDays(MAX_CORRECTED_DAYS_AHEAD))) {
            throw new ApiException("The end can be at most " + MAX_CORRECTED_DAYS_AHEAD + " days from now.",
                    HttpStatus.BAD_REQUEST);
        }
        return new Window(start, end);
    }

    private static final Set<String> MANAGEMENT_ROLES = Set.of("SYSADMIN", "ADMIN", "01", "02");

    /** Deactivate is admin and management only, so only they may activate again. */
    public static void requireMayActivate(Boolean deactivated) {
        if (!Boolean.TRUE.equals(deactivated)) return;
        UserPrincipal user = SecurityUtils.getCurrentUser();
        if (user == null || user.getRole() == null || !MANAGEMENT_ROLES.contains(user.getRole().replaceFirst("(?i)^ROLE_", "").toUpperCase())) {
            throw new ApiException("This package was deactivated by an administrator or management; only they can activate it.",
                    HttpStatus.FORBIDDEN);
        }
    }

    public static boolean isAdministrator() {
        UserPrincipal user = SecurityUtils.getCurrentUser();
        return user != null && user.getRole() != null && ADMIN_ROLES.contains(user.getRole().toUpperCase());
    }

    static String describe(long minutes) {
        if (minutes % 1440 == 0) {
            long days = minutes / 1440;
            return days + (days == 1 ? " day" : " days");
        }
        if (minutes % 60 == 0) {
            long hours = minutes / 60;
            return hours + (hours == 1 ? " hour" : " hours");
        }
        return minutes + " minutes";
    }
}
