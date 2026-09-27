package com.ikonex.ibs_api.subscriber.util;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public final class SubscriberHubStatusUtil {

    private SubscriberHubStatusUtil() {
    }

    /**
     * Reference implementation of the lifecycle rule. The hub derives status in SQL
     * (JdbcSubscriberHubRepository.hubSql) so filtering and counting happen in the
     * database; the two must stay identical (covered by a parity test).
     */
    public static String deriveStatus(Boolean userActive, String accountStatus, String subscriptionStatus,
                                      LocalDate expiryDate, BigDecimal unpaidBalance, LocalDate today) {
        if (Boolean.FALSE.equals(userActive) || "SUSPENDED".equalsIgnoreCase(accountStatus)
                || "SUSPENDED".equalsIgnoreCase(subscriptionStatus)) {
            return "SUSPENDED";
        }
        if (expiryDate == null) {
            return "ACTIVE".equalsIgnoreCase(subscriptionStatus) || "ACTIVE".equalsIgnoreCase(accountStatus)
                    ? "ACTIVE" : "EXPIRED";
        }
        if (expiryDate.isBefore(today)) {
            long daysExpired = ChronoUnit.DAYS.between(expiryDate, today);
            if (daysExpired < 3 && unpaidBalance != null && unpaidBalance.signum() > 0) {
                return "GRACE";
            }
            return "EXPIRED";
        }
        return "ACTIVE";
    }

    public static boolean isExpiringToday(LocalDate expiryDate, LocalDate today) {
        return expiryDate != null && expiryDate.isEqual(today);
    }

    public static boolean isExpiringIn7Days(LocalDate expiryDate, LocalDate today) {
        return expiryDate != null && expiryDate.isAfter(today) && !expiryDate.isAfter(today.plusDays(7));
    }

    public static String expiryText(LocalDate expiryDate, LocalDate today) {
        if (expiryDate == null) return null;
        long days = ChronoUnit.DAYS.between(today, expiryDate);
        if (days < 0) return "Expired " + Math.abs(days) + "d ago";
        if (days == 0) return "Expires today";
        if (days == 1) return "Expires tomorrow";
        return "Expires in " + days + "d";
    }
}
