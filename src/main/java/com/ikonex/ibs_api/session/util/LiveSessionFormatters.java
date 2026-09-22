package com.ikonex.ibs_api.session.util;

import java.time.Duration;
import java.time.LocalDate;

public final class LiveSessionFormatters {

    private LiveSessionFormatters() {
    }

    public static String formatDuration(Duration duration) {
        if (duration == null || duration.isNegative()) {
            duration = Duration.ZERO;
        }
        long totalMinutes = duration.toMinutes();
        long days = totalMinutes / (24 * 60);
        long hours = (totalMinutes % (24 * 60)) / 60;
        long minutes = totalMinutes % 60;
        return days + "d " + hours + "h " + minutes + "m";
    }

    public static String formatExpiry(LocalDate expiryDate, LocalDate today) {
        if (expiryDate == null) {
            return null;
        }
        long days = java.time.temporal.ChronoUnit.DAYS.between(today, expiryDate);
        if (days < 0) {
            return "Expired " + Math.abs(days) + "d ago";
        }
        if (days == 0) {
            return "Expires today";
        }
        if (days == 1) {
            return "Expires tomorrow";
        }
        return "Expires in " + days + "d";
    }
}
