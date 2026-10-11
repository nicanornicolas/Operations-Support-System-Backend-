package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.analytics.report.AnalyticsQuery.Interval;
import com.ikonex.ibs_api.analytics.report.AnalyticsQuery.Period;
import com.ikonex.ibs_api.analytics.report.AnalyticsQuery.Service;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;

/**
 * Turns the analytics query parameters into an {@link AnalyticsQuery}, or a 400 that
 * names the parameter at fault.
 * <p>
 * Company: taken from the signed-in user; only a SYSADMIN may name another one.
 * Router: must be visible to that company (404 otherwise, the same answer as a router
 * that does not exist). Dates: company time zone, weeks start on Monday, presets run
 * to today.
 * <p>
 * Comparison dates:
 * <ul>
 *   <li>DAILY: yesterday.</li>
 *   <li>WEEKLY, MONTHLY, YEARLY (to date): the same number of days from the start of
 *       the previous week, month or year, so a part period is compared with the same
 *       part of the one before.</li>
 *   <li>LAST_YEAR: the calendar year before it.</li>
 *   <li>Custom dates: the same number of days ending the day before {@code from}.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalyticsQueryResolver {

    public static final int MAX_RANGE_DAYS = 366;
    /** Ranges up to this many days are charted by day when no interval is asked for. */
    static final int DAY_INTERVAL_MAX_DAYS = 62;
    private static final String DEFAULT_CURRENCY = "KES";

    private final ScopedQueryService scopedQueryService;
    private final JdbcTemplate jdbcTemplate;

    /** Raw query parameters, exactly as received. */
    public record Params(String companyId, String period, String from, String to, String routerId, String service,
                         String interval) {
    }

    private record Settings(ZoneId zone, String currency) {
    }

    public AnalyticsQuery resolve(Params p) {
        String scope = scopedQueryService.resolveRequestedCompanyScope(blank(p.companyId()));
        Settings settings = settings(scope);
        Long routerId = parseRouterId(p.routerId());
        String routerName = routerId == null ? null : routerName(scope, routerId);
        return resolve(scope, routerId, routerName, p, settings.zone(), settings.currency(),
                LocalDate.now(settings.zone()));
    }

    /** Date and grouping rules only; no database, so the rules can be tested for any "today". */
    static AnalyticsQuery resolve(String scope, Long routerId, String routerName, Params p, ZoneId zone,
                                  String currency, LocalDate today) {
        Service service = parseEnum(Service.class, "service", p.service(), Service.ALL);
        String fromRaw = blank(p.from());
        String toRaw = blank(p.to());
        String periodRaw = blank(p.period());

        Period period;
        LocalDate from;
        LocalDate to;
        LocalDate previousFrom;
        LocalDate previousTo;

        if (fromRaw != null || toRaw != null) {
            if (periodRaw != null) {
                throw bad("period", "send either period or from/to, not both");
            }
            if (fromRaw == null) {
                throw bad("from", "is required when to is given");
            }
            period = Period.CUSTOM;
            from = parseDate("from", fromRaw);
            to = toRaw == null ? from : parseDate("to", toRaw);
            if (from.isAfter(today)) {
                throw bad("from", "cannot be after today (" + today + ")");
            }
            if (to.isAfter(today)) {
                throw bad("to", "cannot be after today (" + today + ")");
            }
            if (to.isBefore(from)) {
                throw bad("to", "cannot be before from");
            }
            long days = ChronoUnit.DAYS.between(from, to) + 1;
            if (days > MAX_RANGE_DAYS) {
                throw bad("to", "the range covers " + days + " days; the most is " + MAX_RANGE_DAYS);
            }
            previousTo = from.minusDays(1);
            previousFrom = previousTo.minusDays(days - 1);
        } else {
            period = parseEnum(Period.class, "period", periodRaw, Period.MONTHLY);
            if (period == Period.CUSTOM) {
                throw bad("period", "CUSTOM needs from (and optionally to)");
            }
            to = today;
            switch (period) {
                case DAILY -> {
                    from = today;
                    previousFrom = today.minusDays(1);
                    previousTo = previousFrom;
                }
                case WEEKLY -> {
                    from = today.with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
                    previousFrom = from.minusWeeks(1);
                    previousTo = previousFrom.plusDays(ChronoUnit.DAYS.between(from, to));
                }
                case MONTHLY -> {
                    from = today.withDayOfMonth(1);
                    previousFrom = from.minusMonths(1);
                    previousTo = previousFrom.withDayOfMonth(
                            Math.min(today.getDayOfMonth(), previousFrom.lengthOfMonth()));
                }
                case YEARLY -> {
                    from = today.withDayOfYear(1);
                    previousFrom = from.minusYears(1);
                    // 29 February has no match the year before: minusYears gives 28 February
                    previousTo = today.minusYears(1);
                }
                default -> { // LAST_YEAR
                    from = today.minusYears(1).withDayOfYear(1);
                    to = from.with(TemporalAdjusters.lastDayOfYear());
                    previousFrom = from.minusYears(1);
                    previousTo = previousFrom.with(TemporalAdjusters.lastDayOfYear());
                }
            }
        }

        return new AnalyticsQuery(scope, routerId, routerName, service, period, from, to, previousFrom, previousTo,
                interval(blank(p.interval()), from, to), zone, currency, today);
    }

    /** One day is always charted by hour. Longer ranges: DAY, WEEK or MONTH; by default DAY up to 62 days, else MONTH. */
    private static Interval interval(String raw, LocalDate from, LocalDate to) {
        if (from.equals(to)) {
            return Interval.HOUR;
        }
        if (raw == null) {
            return ChronoUnit.DAYS.between(from, to) + 1 <= DAY_INTERVAL_MAX_DAYS ? Interval.DAY : Interval.MONTH;
        }
        Interval interval = parseEnum(Interval.class, "interval", raw, Interval.DAY);
        if (interval == Interval.HOUR) {
            throw bad("interval", "HOUR is only for a single day; use DAY, WEEK or MONTH");
        }
        return interval;
    }

    private Settings settings(String scope) {
        if (scope != null) {
            try {
                List<Settings> rows = jdbcTemplate.query("""
                        SELECT ts.timezone, ts.currency
                        FROM tenant_settings ts
                        JOIN companies c ON c.id = ts.tenant_id
                        WHERE c.code = ?
                        """, (rs, i) -> new Settings(zone(rs.getString("timezone")), currency(rs.getString("currency"))),
                        scope);
                if (!rows.isEmpty()) {
                    return rows.get(0);
                }
            } catch (DataAccessException ex) {
                log.warn("Analytics: company settings unreadable for {}; using {} and {}", scope,
                        BusinessTime.EAT_ZONE, DEFAULT_CURRENCY, ex);
            }
        }
        return new Settings(BusinessTime.EAT_ZONE, DEFAULT_CURRENCY);
    }

    private static ZoneId zone(String value) {
        try {
            return value == null || value.isBlank() ? BusinessTime.EAT_ZONE : ZoneId.of(value.trim());
        } catch (java.time.DateTimeException ex) {
            return BusinessTime.EAT_ZONE;
        }
    }

    private static String currency(String value) {
        return value == null || value.isBlank() ? DEFAULT_CURRENCY : value.trim().toUpperCase(Locale.ROOT);
    }

    private String routerName(String scope, long routerId) {
        List<String> names = jdbcTemplate.query("""
                SELECT nd.name FROM network_device nd
                WHERE nd.id = ? AND (CAST(? AS varchar) IS NULL OR nd.company_id = CAST(? AS varchar))
                """, (rs, i) -> rs.getString("name"), routerId, scope, scope);
        if (names.isEmpty()) {
            throw new ApiException("ROUTER_NOT_FOUND: routerId " + routerId + " is not a router of this company",
                    HttpStatus.NOT_FOUND);
        }
        return names.get(0);
    }

    private static Long parseRouterId(String raw) {
        String value = blank(raw);
        if (value == null || value.equalsIgnoreCase("all")) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw bad("routerId", "must be a router id");
        }
    }

    private static LocalDate parseDate(String field, String raw) {
        try {
            return LocalDate.parse(raw);
        } catch (DateTimeParseException ex) {
            throw bad(field, "must be a date as YYYY-MM-DD");
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String field, String raw, E fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException ex) {
            throw bad(field, "must be one of " + java.util.Arrays.toString(type.getEnumConstants()));
        }
    }

    static ApiException bad(String field, String problem) {
        return new ApiException("INVALID_PARAMETER " + field + ": " + problem, HttpStatus.BAD_REQUEST);
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
