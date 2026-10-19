package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.config.BulkAlertProperties;
import com.ikonex.ibs_api.bulkalerts.core.domain.AlertStatus;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Runs scheduled campaigns (ONE_TIME, EOD, BEOD, RECURRING) when due.
 * The next run is saved BEFORE sending, so a crash mid-send can never make the
 * same run fire twice. A campaign that keeps failing validation is paused.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CampaignScheduler {

    private final BulkAlertRepository alerts;
    private final CampaignService campaigns;
    private final CampaignSchedule schedule;
    private final BulkAlertProperties properties;

    @Scheduled(fixedDelayString = "${bulkalerts.scheduler.poll-interval-ms:60000}",
            initialDelayString = "${bulkalerts.scheduler.initial-delay-ms:45000}")
    public void runDue() {
        if (!properties.getScheduler().isEnabled()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        List<BulkAlert> due;
        try {
            due = alerts.findDueCampaigns(now);
        } catch (Exception e) {
            log.error("[BulkAlerts] Could not load due campaigns", e);
            return;
        }
        for (BulkAlert alert : due) {
            runOne(alert, now);
        }
    }

    private void runOne(BulkAlert alert, LocalDateTime now) {
        alert.setNextRunAt(schedule.nextRun(alert, now));
        alerts.save(alert);
        try {
            campaigns.runScheduled(alert);
        } catch (BulkAlertException e) {
            log.warn("[BulkAlerts] Scheduled campaign {} paused: {} {}", alert.getAlertNo(), e.getMessage(), e.getDetails());
            alert.setStatus(AlertStatus.PAUSED);
            alert.setNextRunAt(null);
            alert.setUpdatedBy("scheduler");
            alerts.save(alert);
        } catch (Exception e) {
            log.error("[BulkAlerts] Scheduled campaign {} failed; will try again at its next run ({}).",
                    alert.getAlertNo(), alert.getNextRunAt(), e);
        }
    }
}
