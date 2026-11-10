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
