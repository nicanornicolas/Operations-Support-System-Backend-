package com.ikonex.ibs_api.common.util;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;

/**
 * Timestamp rules for API responses (BACKEND_API_CONCERNS #19).
 * <p>
 * The database columns are {@code timestamp without time zone} holding
 * Africa/Nairobi wall-clock time (the Postgres server timezone, the JVM default set
 * by TimeZoneConfig, and what FreeRADIUS writes). A bare LocalDateTime in JSON has
 * no offset and a browser would read it in its own zone, so every API timestamp
 * is converted here to an {@link Instant}, which Jackson writes as UTC ISO-8601
 * with a trailing {@code Z}. Date-only business fields (expiry dates) stay
 * {@code LocalDate} and are documented as Africa/Nairobi calendar dates.
 */
public final class ApiTime {

    private ApiTime() {
    }

    /** Interprets a DB wall-clock value as Africa/Nairobi time. Null-safe. */
    public static Instant fromEat(LocalDateTime eatWallClock) {
        return eatWallClock == null ? null : eatWallClock.atZone(BusinessTime.EAT_ZONE).toInstant();
    }

    /** Same as {@link #fromEat(LocalDateTime)} for a JDBC timestamp column. Null-safe. */
    public static Instant fromEat(Timestamp eatWallClock) {
        return eatWallClock == null ? null : fromEat(eatWallClock.toLocalDateTime());
    }
}
