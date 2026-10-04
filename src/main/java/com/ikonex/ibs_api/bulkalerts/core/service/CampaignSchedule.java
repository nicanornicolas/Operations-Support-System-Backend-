package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.config.BulkAlertProperties;
import com.ikonex.ibs_api.bulkalerts.core.domain.ScheduleType;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/** Works out when a scheduled campaign runs next. */
@Component
@RequiredArgsConstructor
public class CampaignSchedule {

    private final BulkAlertProperties properties;

    /** First run after activation, or null when the campaign is sent manually (IMMEDIATE). */
    public LocalDateTime firstRun(BulkAlert alert, LocalDateTime now) {
        LocalDateTime earliest = earliest(alert, now);
        LocalDateTime run = switch (alert.getScheduleType()) {
            case IMMEDIATE -> null;
            case ONE_TIME -> alert.getScheduledAt();
            case EOD -> nextDaily(properties.getScheduler().getEodTime(), earliest);
            case BEOD -> nextDaily(properties.getScheduler().getBeodTime(), earliest);
            case RECURRING -> alert.getScheduledAt() != null && !alert.getScheduledAt().isBefore(earliest)
                    ? alert.getScheduledAt() : earliest;
        };
        return withinEndDate(alert, run);
    }

    /** Next run after one has just happened, or null when the campaign is finished. */
    public LocalDateTime nextRun(BulkAlert alert, LocalDateTime lastRun) {
        LocalDateTime next = switch (alert.getScheduleType()) {
            case IMMEDIATE, ONE_TIME -> null;
            case EOD, BEOD -> alert.getNextRunAt() == null ? null : alert.getNextRunAt().plusDays(1);
            case RECURRING -> {
                LocalDateTime candidate = alert.getNextRunAt() == null ? lastRun : alert.getNextRunAt();
                // Skip missed slots (e.g. after downtime) instead of sending a burst.
                do {
                    candidate = alert.getFrequencyUnit().addTo(candidate, alert.getFrequencyValue());
                } while (!candidate.isAfter(lastRun));
                yield candidate;
            }
        };
        return withinEndDate(alert, next);
    }

    private static LocalDateTime earliest(BulkAlert alert, LocalDateTime now) {
        if (alert.getStartDate() != null) {
            LocalDateTime start = alert.getStartDate().atStartOfDay();
            return start.isAfter(now) ? start : now;
        }
        return now;
    }

    private static LocalDateTime nextDaily(LocalTime time, LocalDateTime from) {
        LocalDateTime today = from.toLocalDate().atTime(time);
        return today.isBefore(from) ? today.plusDays(1) : today;
    }

    private static LocalDateTime withinEndDate(BulkAlert alert, LocalDateTime run) {
        if (run == null) {
            return null;
        }
        LocalDate end = alert.getEndDate();
        return end != null && run.toLocalDate().isAfter(end) ? null : run;
    }

    public static boolean isScheduled(BulkAlert alert) {
        return alert.getScheduleType() != ScheduleType.IMMEDIATE;
    }
}
