package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.common.util.BusinessTime;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The resolved reporting context of one analytics request: who, which router, which
 * dates and how the charts are grouped. Built by {@link AnalyticsQueryResolver}.
 * <p>
 * Dates are calendar dates in the company's time zone, both ends inclusive. The
 * timestamp columns hold Africa/Nairobi wall-clock time, so the *Ts() methods turn a
 * company-local day boundary into that storage time; ranges are half-open [from, to).
 *
 * @param companyCode effective company, null = all companies (SYSADMIN on "all companies")
 * @param routerId    network_device.id, the id payments, ledger postings and hotspot
 *                    sessions carry as their router; null = all routers
 * @param period      the preset, or CUSTOM when from/to were given
 * @param today       today in the company's time zone
 */
public record AnalyticsQuery(String companyCode, Long routerId, String routerName, Service service, Period period,
                             LocalDate from, LocalDate to, LocalDate previousFrom, LocalDate previousTo,
                             Interval interval, ZoneId zone, String currency, LocalDate today) {

    public enum Period { DAILY, WEEKLY, MONTHLY, YEARLY, LAST_YEAR, CUSTOM }

    public enum Service { ALL, HOTSPOT, PPPOE }

    public enum Interval {
        HOUR("hour", "1 hour"), DAY("day", "1 day"), WEEK("week", "7 days"), MONTH("month", "1 month");

        /** date_trunc unit. */
        public final String unit;
        /** PostgreSQL interval of one bucket. */
        public final String step;

        Interval(String unit, String step) {
            this.unit = unit;
            this.step = step;
        }
    }

    /** One chart bucket: where it starts in company-local time, and how it is labelled. */
    public record Bucket(LocalDateTime start, String label) {
    }

    public LocalDateTime fromTs() {
        return storage(from);
    }

    /** Exclusive end: the start of the day after {@code to}. */
    public LocalDateTime toTs() {
        return storage(to.plusDays(1));
    }

    public LocalDateTime previousFromTs() {
        return storage(previousFrom);
    }

    public LocalDateTime previousToTs() {
        return storage(previousTo.plusDays(1));
    }

    /** Now, as the timestamp columns store it. */
    public LocalDateTime nowTs() {
        return BusinessTime.nowEat();
    }

    /** Start of a company-local day as Africa/Nairobi wall-clock time. */
    public LocalDateTime storage(LocalDate localDay) {
        return localDay.atStartOfDay(zone).withZoneSameInstant(BusinessTime.EAT_ZONE).toLocalDateTime();
    }

    public ZonedDateTime zoned(LocalDateTime localTime) {
        return localTime.atZone(zone);
    }

    public boolean singleDay() {
        return from.equals(to);
    }

    public long days() {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    /** The same context over the comparison dates, so every measure can be read for both. */
    public AnalyticsQuery previous() {
        return new AnalyticsQuery(companyCode, routerId, routerName, service, period, previousFrom, previousTo,
                previousFrom, previousTo, interval, zone, currency, today);
    }

    /** The same context for other dates (targets, rolling windows), grouped by day. */
    public AnalyticsQuery withDates(LocalDate newFrom, LocalDate newTo) {
        return new AnalyticsQuery(companyCode, routerId, routerName, Service.ALL, Period.CUSTOM, newFrom, newTo,
                newFrom, newTo, newFrom.equals(newTo) ? Interval.HOUR : Interval.DAY, zone, currency, today);
    }

    /** The same context with all services and one bucket per day (one per hour for a single day): the export. */
    public AnalyticsQuery forExport() {
        return new AnalyticsQuery(companyCode, routerId, routerName, Service.ALL, period, from, to, previousFrom,
                previousTo, singleDay() ? Interval.HOUR : Interval.DAY, zone, currency, today);
    }

    public List<Bucket> buckets() {
        return buckets(from, to, interval);
    }

    public List<Bucket> previousBuckets() {
        return buckets(previousFrom, previousTo, interval);
    }

    /**
     * Bucket starts as date_trunc produces them: a week starts on Monday, a month on
     * the 1st, so the first bucket can start before {@code from}. Only the part inside
     * the range is ever summed into it.
     */
    static List<Bucket> buckets(LocalDate from, LocalDate to, Interval interval) {
        List<Bucket> out = new ArrayList<>();
        switch (interval) {
            case HOUR -> {
                for (int h = 0; h < 24; h++) {
                    out.add(new Bucket(from.atTime(h, 0), String.format("%02d:00", h)));
                }
            }
            case DAY -> {
                DateTimeFormatter f = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
                for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                    out.add(new Bucket(d.atStartOfDay(), d.format(f)));
                }
            }
            case WEEK -> {
                DateTimeFormatter f = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
                LocalDate d = from.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
                for (; !d.isAfter(to); d = d.plusWeeks(1)) {
                    out.add(new Bucket(d.atStartOfDay(), (d.isBefore(from) ? from : d).format(f)));
                }
            }
            case MONTH -> {
                DateTimeFormatter f = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
                for (LocalDate d = from.withDayOfMonth(1); !d.isAfter(to); d = d.plusMonths(1)) {
                    out.add(new Bucket(d.atStartOfDay(), d.format(f)));
                }
            }
        }
        return out;
    }
}
