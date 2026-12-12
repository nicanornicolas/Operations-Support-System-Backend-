package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.analytics.report.AnalyticsQueryResolver.Params;
import com.ikonex.ibs_api.analytics.report.AnalyticsReport.CountTrend;
import com.ikonex.ibs_api.analytics.report.AnalyticsReport.PaymentsTrend;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Amount;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class AnalyticsReportShapesTest {

    private static AnalyticsQuery query(String service) {
        return AnalyticsQueryResolver.resolve("CMP", null, null,
                new Params(null, null, "2026-10-01", "2026-10-03", null, service, null),
                ZoneId.of("Africa/Nairobi"), "KES", LocalDate.of(2026, 10, 10));
    }

    private static Amount amount(String value, long count) {
        return new Amount(new BigDecimal(value), count);
    }

    @Test
    void bucketsAreMatchedByPositionAndEmptyOnesAreZero() {
        AnalyticsQuery q = query("ALL");
        PaymentsTrend trend = AnalyticsReportService.paymentsTrend(q,
                Map.of(LocalDateTime.of(2026, 10, 1, 0, 0), amount("100.00", 2),
                        LocalDateTime.of(2026, 10, 3, 0, 0), amount("50.00", 1)),
                Map.of(LocalDateTime.of(2026, 9, 28, 0, 0), amount("60.00", 1)),
                Map.of(LocalDateTime.of(2026, 10, 1, 0, 0), new BigDecimal("30.00")), true);

        assertEquals(3, trend.points().size());
        assertEquals("100.00", trend.points().get(0).currentAmount());
        // 1 Oct lines up with 28 Sep, the first comparison day
        assertEquals("60.00", trend.points().get(0).previousAmount());
        assertEquals("2026-09-28T00:00+03:00", trend.points().get(0).previousBucketStart());
        assertEquals("0.00", trend.points().get(1).currentAmount());
        assertEquals("150.00", trend.currentTotal());
        assertEquals("60.00", trend.previousTotal());
        assertEquals("30.00", trend.expenseTotal());
        assertEquals("120.00", trend.netTotal());
        assertEquals("150.00", trend.deltaPercent());
        assertEquals("UP", trend.comparison());
        assertEquals(3, trend.paymentCount());
    }

    @Test
    void aServiceFilterLeavesExpensesOut() {
        PaymentsTrend trend = AnalyticsReportService.paymentsTrend(query("HOTSPOT"), Map.of(), Map.of(), Map.of(), false);
        assertFalse(trend.expensesIncluded());
        assertNull(trend.expenseTotal());
        assertNull(trend.netTotal());
        assertNull(trend.points().get(0).expenseAmount());
    }

    @Test
    void nothingToCompareWithIsNotAPercentage() {
        PaymentsTrend trend = AnalyticsReportService.paymentsTrend(query("ALL"),
                Map.of(LocalDateTime.of(2026, 10, 2, 0, 0), amount("10.00", 1)), Map.of(), Map.of(), true);
        assertNull(trend.deltaPercent());
        assertEquals("NO_PREVIOUS", trend.comparison());

        CountTrend counts = AnalyticsReportService.countTrend(query("ALL"),
                Map.of(LocalDateTime.of(2026, 10, 2, 0, 0), 4L), Map.of(), 3L);
        assertNull(counts.deltaPercent());
        assertEquals(4, counts.currentTotal());
        assertEquals(3L, counts.peak());
    }

    @Test
    void sharesAndChangesNeverDivideByZero() {
        assertEquals("0.00", AnalyticsReportService.share(new BigDecimal("5"), BigDecimal.ZERO));
        assertEquals("25.00", AnalyticsReportService.share(new BigDecimal("5"), new BigDecimal("20")));
        assertEquals("-50.00", AnalyticsReportService.delta(new BigDecimal("5"), new BigDecimal("10")));
        assertEquals("FLAT", AnalyticsReportService.comparison(BigDecimal.TEN, BigDecimal.TEN));
    }

    @Test
    void csvCellsAreQuotedAndNeverRunAsFormulas() {
        assertEquals("\"plain\"", AnalyticsCsvExport.Csv.cell("plain"));
        assertEquals("\"say \"\"hi\"\"\"", AnalyticsCsvExport.Csv.cell("say \"hi\""));
        assertEquals("\"'=HYPERLINK(1)\"", AnalyticsCsvExport.Csv.cell("=HYPERLINK(1)"));
        assertEquals("\"'@router\"", AnalyticsCsvExport.Csv.cell("@router"));
        // numbers stay numbers, also negative ones
        assertEquals("\"-12.50\"", AnalyticsCsvExport.Csv.cell("-12.50"));
        assertEquals("\"42\"", AnalyticsCsvExport.Csv.cell(42L));
        assertEquals("\"\"", AnalyticsCsvExport.Csv.cell(null));
    }
}
