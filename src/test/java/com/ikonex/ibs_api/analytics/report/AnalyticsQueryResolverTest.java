package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.analytics.report.AnalyticsQuery.Interval;
import com.ikonex.ibs_api.analytics.report.AnalyticsQuery.Period;
import com.ikonex.ibs_api.analytics.report.AnalyticsQueryResolver.Params;
import com.ikonex.ibs_api.common.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Period, comparison and grouping rules. "Today" is Saturday 10 October 2026 unless a test says otherwise. */
class AnalyticsQueryResolverTest {

    private static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 10);

    private static AnalyticsQuery resolve(LocalDate today, String period, String from, String to, String interval) {
        return AnalyticsQueryResolver.resolve("CMP-ADR-001", null, null,
                new Params(null, period, from, to, null, null, interval), NAIROBI, "KES", today);
    }

    private static void assertRejected(String field, String period, String from, String to, String interval) {
        ApiException ex = assertThrows(ApiException.class, () -> resolve(TODAY, period, from, to, interval));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertTrue(ex.getMessage().startsWith("INVALID_PARAMETER " + field + ":"), ex.getMessage());
    }

    @Test
    void noPeriodMeansThisMonthToDateAgainstTheSameDaysOfLastMonth() {
        AnalyticsQuery q = resolve(TODAY, null, null, null, null);
        assertEquals(Period.MONTHLY, q.period());
        assertEquals(LocalDate.of(2026, 10, 1), q.from());
        assertEquals(TODAY, q.to());
        assertEquals(LocalDate.of(2026, 9, 1), q.previousFrom());
        assertEquals(LocalDate.of(2026, 9, 10), q.previousTo());
        assertEquals(Interval.DAY, q.interval());
        assertEquals(10, q.buckets().size());
    }

    @Test
    void aMonthEndIsComparedWithTheWholeShorterMonthBefore() {
        AnalyticsQuery q = resolve(LocalDate.of(2026, 3, 31), "monthly", null, null, null);
        assertEquals(LocalDate.of(2026, 2, 1), q.previousFrom());
        assertEquals(LocalDate.of(2026, 2, 28), q.previousTo());
    }

    @Test
    void aWeekStartsOnMondayAndIsComparedWithTheSameDaysOfTheWeekBefore() {
        AnalyticsQuery q = resolve(TODAY, "WEEKLY", null, null, null);
        assertEquals(LocalDate.of(2026, 10, 5), q.from());
        assertEquals(LocalDate.of(2026, 9, 28), q.previousFrom());
        assertEquals(LocalDate.of(2026, 10, 3), q.previousTo());
    }

    @Test
    void oneDayIsChartedByHourWhateverIntervalIsAsked() {
        AnalyticsQuery q = resolve(TODAY, "DAILY", null, null, "MONTH");
        assertEquals(Interval.HOUR, q.interval());
        assertEquals(24, q.buckets().size());
        assertEquals(LocalDate.of(2026, 10, 9), q.previousFrom());
    }

    @Test
    void theYearToDateIsChartedByMonthAndComparedWithLastYearToTheSameDate() {
        AnalyticsQuery q = resolve(TODAY, "YEARLY", null, null, null);
        assertEquals(LocalDate.of(2026, 1, 1), q.from());
        assertEquals(LocalDate.of(2025, 1, 1), q.previousFrom());
        assertEquals(LocalDate.of(2025, 10, 10), q.previousTo());
        assertEquals(Interval.MONTH, q.interval());
        assertEquals(10, q.buckets().size());
    }

    @Test
    void lastYearIsTheWholeCalendarYear() {
        AnalyticsQuery q = resolve(TODAY, "last_year", null, null, null);
        assertEquals(LocalDate.of(2025, 1, 1), q.from());
        assertEquals(LocalDate.of(2025, 12, 31), q.to());
        assertEquals(LocalDate.of(2024, 1, 1), q.previousFrom());
        assertEquals(LocalDate.of(2024, 12, 31), q.previousTo());
    }

    @Test
    void customDatesCompareWithTheSameNumberOfDaysJustBefore() {
        AnalyticsQuery q = resolve(TODAY, null, "2026-10-01", "2026-10-10", "WEEK");
        assertEquals(Period.CUSTOM, q.period());
        assertEquals(LocalDate.of(2026, 9, 21), q.previousFrom());
        assertEquals(LocalDate.of(2026, 9, 30), q.previousTo());
        assertEquals(Interval.WEEK, q.interval());
        // weeks start on Monday: 28 Sep (holding 1-4 Oct) and 5 Oct
        assertEquals(2, q.buckets().size());
        assertEquals(LocalDateTime.of(2026, 9, 28, 0, 0), q.buckets().get(0).start());
    }

    @Test
    void anEndDateLeftOutMeansThatOneDay() {
        AnalyticsQuery q = resolve(TODAY, null, "2026-10-03", null, null);
        assertEquals(q.from(), q.to());
        assertEquals(Interval.HOUR, q.interval());
    }

    @Test
    void theRangeIsHalfOpenInStorageTime() {
        AnalyticsQuery q = resolve(TODAY, null, "2026-10-01", "2026-10-02", null);
        assertEquals(LocalDateTime.of(2026, 10, 1, 0, 0), q.fromTs());
        assertEquals(LocalDateTime.of(2026, 10, 3, 0, 0), q.toTs());
    }

    @Test
    void aCompanyInAnotherTimeZoneGetsItsOwnDayBoundaries() {
        AnalyticsQuery q = AnalyticsQueryResolver.resolve("X", null, null,
                new Params(null, null, "2026-10-01", null, null, null, null), ZoneId.of("UTC"), "USD", TODAY);
        // midnight UTC is 03:00 in Nairobi, which is how the columns are stored
        assertEquals(LocalDateTime.of(2026, 10, 1, 3, 0), q.fromTs());
    }

    @Test
    void badFiltersNameTheParameter() {
        assertRejected("to", null, "2026-10-01", "2026-10-11", null);       // after today
        assertRejected("from", null, "2026-10-11", null, null);             // after today
        assertRejected("to", null, "2026-10-05", "2026-10-01", null);       // reversed
        assertRejected("to", null, "2025-10-09", "2026-10-10", null);       // 367 days
        assertRejected("from", null, null, "2026-10-01", null);             // to without from
        assertRejected("period", "DAILY", "2026-10-01", null, null);        // both
        assertRejected("period", "FORTNIGHT", null, null, null);
        assertRejected("from", null, "01/10/2026", null, null);
        assertRejected("interval", "MONTHLY", null, null, "HOUR");
        assertRejected("interval", "MONTHLY", null, null, "QUARTER");
        ApiException service = assertThrows(ApiException.class, () -> AnalyticsQueryResolver.resolve("X", null, null,
                new Params(null, null, null, null, null, "TV", null), NAIROBI, "KES", TODAY));
        assertTrue(service.getMessage().startsWith("INVALID_PARAMETER service:"));
    }

    @Test
    void exactly366DaysIsAllowed() {
        assertEquals(366, resolve(TODAY, null, "2025-10-10", "2026-10-10", null).days());
    }
}
