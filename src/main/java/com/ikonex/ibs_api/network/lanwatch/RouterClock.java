package com.ikonex.ibs_api.network.lanwatch;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;

/**
 * How far a router's clock is from ours, read from {@code /system/clock/print}.
 * <p>
 * Why it matters: session records (radacct) take their start and update times from the
 * router's clock. A router that is hours slow makes every purchase on it look "Paid, not
 * connected" (the session seems to start before the payment) and every customer look
 * offline (the last report seems hours old). ADRINOLD-WESTLANDS, 2026-10-23: 4 h 57 min slow
 * after a restart, its NTP client stuck on a server name that had been resolved wrongly.
 */
public final class RouterClock {

    /** RouterOS 7.10 and later print 2026-10-23; older versions oct/23/2026. */
    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter OLD_DATE = DateTimeFormatter.ofPattern("MMM/dd/yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static final String NTP_DISABLED = "DISABLED";

    private RouterClock() {
    }

    /**
     * @param offsetSeconds router time minus our time; negative when the router is slow
     * @param zone          the router's own UTC offset, used to set it in its own local time
     * @param oldDateFormat true when the router prints dates as oct/23/2026
     */
    public record Reading(int offsetSeconds, ZoneOffset zone, boolean oldDateFormat) {
    }

    /** The reading, or null when the reply cannot be understood. */
    public static Reading read(Map<String, String> clock, Instant now) {
        if (clock == null) {
            return null;
        }
        String dateText = clock.get("date");
        String timeText = clock.get("time");
        ZoneOffset zone = zone(clock.get("gmt-offset"));
        if (dateText == null || timeText == null || zone == null) {
            return null;
        }
        try {
            boolean old = dateText.contains("/");
            LocalDate date = old ? LocalDate.parse(capitalise(dateText.trim()), OLD_DATE) : LocalDate.parse(dateText.trim(), ISO_DATE);
            LocalTime time = LocalTime.parse(timeText.trim(), TIME);
            Instant routerNow = LocalDateTime.of(date, time).toInstant(zone);
            long offset = routerNow.getEpochSecond() - now.getEpochSecond();
            return new Reading((int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, offset)), zone, old);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    /** True when the clock is further off than the tolerance. */
    public static boolean wrong(Reading reading, int toleranceSeconds) {
        return reading != null && Math.abs((long) reading.offsetSeconds()) > toleranceSeconds;
    }

    /**
     * The NTP client's state as stored: the router's own status word (synchronized, waiting,
     * ...), {@link #NTP_DISABLED} when the client is off, null when it cannot be read.
     */
    public static String ntpStatus(Map<String, String> ntp) {
        if (ntp == null) {
            return null;
        }
        String enabled = ntp.get("enabled");
        if ("false".equalsIgnoreCase(enabled) || "no".equalsIgnoreCase(enabled)) {
            return NTP_DISABLED;
        }
        String status = ntp.get("status");
        if (status == null || status.isBlank()) {
            return null;
        }
        String trimmed = status.trim();
        return trimmed.substring(0, Math.min(trimmed.length(), 40));
    }

    public static boolean synchronised(String ntpStatus) {
        return ntpStatus != null && ntpStatus.toLowerCase(Locale.ROOT).startsWith("synchroni");
    }

    /** {@code =date=} and {@code =time=} that set the router to {@code now} in its own local time. */
    public static String[] setCommandParams(Reading reading, Instant now) {
        LocalDateTime local = LocalDateTime.ofInstant(now, reading.zone());
        String date = reading.oldDateFormat()
                ? local.toLocalDate().format(OLD_DATE).toLowerCase(Locale.ROOT)
                : local.toLocalDate().format(ISO_DATE);
        return new String[]{"=date=" + date, "=time=" + local.toLocalTime().format(TIME)};
    }

    /** "4 h 57 min slow", "2 min fast", "on time". */
    public static String describe(int offsetSeconds) {
        long abs = Math.abs((long) offsetSeconds);
        if (abs < 60) {
            return "on time";
        }
        long hours = abs / 3600;
        long minutes = (abs % 3600) / 60;
        String amount = hours > 0 ? hours + " h " + minutes + " min" : minutes + " min";
        return amount + (offsetSeconds < 0 ? " slow" : " fast");
    }

    /** +03:00, -05:30, or seconds east of UTC (10800). */
    static ZoneOffset zone(String gmtOffset) {
        if (gmtOffset == null || gmtOffset.isBlank()) {
            return null;
        }
        String value = gmtOffset.trim();
        try {
            if (value.matches("[+-]?\\d+")) {
                return ZoneOffset.ofTotalSeconds(Integer.parseInt(value));
            }
            return ZoneOffset.of(value.startsWith("+") || value.startsWith("-") ? value : "+" + value);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String capitalise(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1).toLowerCase(Locale.ROOT);
    }
}
