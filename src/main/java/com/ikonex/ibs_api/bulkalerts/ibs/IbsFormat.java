package com.ikonex.ibs_api.bulkalerts.ibs;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** How IBS values appear inside messages. */
final class IbsFormat {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

    private IbsFormat() {
    }

    /** 1.00 -> "1", 1500.50 -> "1,500.50". */
    static String amount(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal v = value.stripTrailingZeros();
        return v.scale() <= 0 ? String.format(Locale.ENGLISH, "%,d", v.longValueExact()) : String.format(Locale.ENGLISH, "%,.2f", value);
    }

    static String dateTime(LocalDateTime value) {
        return value == null ? null : value.format(DATE_TIME);
    }

    static String date(LocalDate value) {
        return value == null ? null : value.format(DATE);
    }
}
