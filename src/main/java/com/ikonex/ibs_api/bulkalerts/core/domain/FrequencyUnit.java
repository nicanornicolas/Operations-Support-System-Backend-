package com.ikonex.ibs_api.bulkalerts.core.domain;

import java.time.LocalDateTime;

/** Interval unit for RECURRING campaigns. */
public enum FrequencyUnit {
    MINUTES,
    HOURS,
    DAYS,
    WEEKS,
    MONTHS;

    public LocalDateTime addTo(LocalDateTime time, int amount) {
        return switch (this) {
            case MINUTES -> time.plusMinutes(amount);
            case HOURS -> time.plusHours(amount);
            case DAYS -> time.plusDays(amount);
            case WEEKS -> time.plusWeeks(amount);
            case MONTHS -> time.plusMonths(amount);
        };
    }
}
