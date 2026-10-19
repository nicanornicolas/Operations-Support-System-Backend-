package com.ikonex.ibs_api.bulkalerts.core.domain;

/** When a manual/scheduled campaign runs. Event-triggered alerts send IMMEDIATE. */
public enum ScheduleType {
    IMMEDIATE,
    ONE_TIME,
    /** End of day (bulkalerts.scheduler.eod-time). */
    EOD,
    /** Beginning of day (bulkalerts.scheduler.beod-time). */
    BEOD,
    RECURRING
}
