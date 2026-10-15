package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.analytics.report.AnalyticsQuery.Bucket;
import com.ikonex.ibs_api.analytics.report.AnalyticsReport.*;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Amount;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.CodeAmount;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Lifecycle;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Payers;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.RevenueTotals;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.SessionTotals;
import com.ikonex.ibs_api.analytics.report.AnalyticsReportRepository.Traffic;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * The analytics CSV: what was asked for, a summary, payment methods, revenue and data
 * usage per day (per hour for a single day) and, for all routers, one row per router.
 * The service filter never applies to the export.
 * <p>
 * Everything is read before a single line is written, so a failed read is an error
 * response and never half a file.
 */
@Service
@RequiredArgsConstructor
public class AnalyticsCsvExport {

    private final AnalyticsReportRepository repository;
    private final AnalyticsReportService reportService;

    public record File(String filename, String content) {
    }

    public File export(AnalyticsQuery asked) {
        AnalyticsQuery q = asked.forExport();
        Lifecycle lifecycle = repository.lifecycle(q);
        long joined = repository.newSubscriberSeries(q).values().stream().mapToLong(Long::longValue).sum();
        RevenueTotals revenue = repository.revenueTotals(q);
        Payers payers = repository.payers(q);
        Payers last30 = repository.payers(q.withDates(
                q.today().minusDays(AnalyticsReportService.ARPU_WINDOW_DAYS - 1L), q.today()));
        SessionTotals sessions = repository.sessionTotals(q);
        AnalyticsReportRepository.Overdue overdue = repository.overdue(q);
        List<CodeAmount> methods = repository.paymentMethods(q);
        Map<LocalDateTime, Amount> revenueSeries = repository.revenueSeries(q, AnalyticsQuery.Service.ALL);
        Map<LocalDateTime, Traffic> usage = repository.usageSeries(q);
        RouterTable routers = q.routerId() == null ? reportService.routerTable(q) : null;

        Csv csv = new Csv();
        csv.row("Analytics export");
        csv.row("Company", q.companyCode() == null ? "All companies" : q.companyCode());
        csv.row("Router", q.routerId() == null ? "All routers" : q.routerName());
        csv.row("Period", q.period().name());
        csv.row("From", q.from());
        csv.row("To", q.to());
        csv.row("Time zone", q.zone().getId());
        csv.row("Currency", q.currency());
        csv.row("Exported at", Instant.now());
        csv.blank();

        csv.row("Summary");
        csv.row("Measure", "Value");
        csv.row("Active subscribers", lifecycle.pppoeActive() + lifecycle.hotspotActive());
        csv.row("New subscribers", joined);
        csv.row("Revenue", AnalyticsReportService.str(revenue.revenue()));
        csv.row("Expenses", AnalyticsReportService.str(revenue.expenses()));
        csv.row("Net", AnalyticsReportService.str(revenue.revenue().subtract(revenue.expenses())));
        csv.row("ARPU (last " + AnalyticsReportService.ARPU_WINDOW_DAYS + " days)", last30.customers() == 0 ? ""
                : AnalyticsReportService.str(last30.amount().divide(BigDecimal.valueOf(last30.customers()), 2,
                java.math.RoundingMode.HALF_UP)));
        csv.row("Payments received", payers.payments());
        csv.row("Paying customers", payers.customers());
        csv.row("Sessions", sessions.sessions());
        csv.row("Average session (seconds)", sessions.averageSeconds() == null ? "" : sessions.averageSeconds());
        csv.row("Data transferred (bytes)", sessions.uploadBytes() + sessions.downloadBytes());
        csv.row("Download (bytes)", sessions.downloadBytes());
        csv.row("Upload (bytes)", sessions.uploadBytes());
        csv.row("Overdue amount", AnalyticsReportService.str(overdue.amount()));
        csv.row("Overdue invoices", overdue.invoices());
        csv.blank();

        csv.row("Payment methods");
        csv.row("Method", "Amount", "Payments");
        for (CodeAmount method : methods) {
            csv.row(method.code(), AnalyticsReportService.str(method.amount()), method.count());
        }
        csv.blank();

        DateTimeFormatter stamp = q.singleDay() ? DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                : DateTimeFormatter.ISO_LOCAL_DATE;
        String when = q.singleDay() ? "Hour" : "Date";
        csv.row(q.singleDay() ? "Hourly revenue" : "Daily revenue");
        csv.row(when, "Revenue", "Postings");
        for (Bucket bucket : q.buckets()) {
            Amount amount = revenueSeries.get(bucket.start());
            csv.row(bucket.start().format(stamp), amount == null ? "0.00" : AnalyticsReportService.str(amount.amount()),
                    amount == null ? 0 : amount.count());
        }
        csv.blank();

        csv.row(q.singleDay() ? "Hourly data usage" : "Daily data usage");
        csv.row(when, "Download (bytes)", "Upload (bytes)", "Total (bytes)", "Sessions started");
        for (Bucket bucket : q.buckets()) {
            Traffic t = usage.get(bucket.start());
            csv.row(bucket.start().format(stamp), t == null ? 0 : t.downloadBytes(), t == null ? 0 : t.uploadBytes(),
                    t == null ? 0 : t.downloadBytes() + t.uploadBytes(), t == null ? 0 : t.sessions());
        }

        if (routers != null) {
            csv.blank();
            csv.row("Routers");
            csv.row("Router", "Status", "Subscribers", "Revenue", "Sessions", "Data (bytes)", "Share %");
            for (RouterPerformance r : routers.rows()) {
                csv.row(r.routerName(), r.status(), r.subscriberCount(), r.revenueAmount(), r.sessionCount(),
                        r.dataTransferredBytes(), r.revenueSharePercent());
            }
            csv.row("Not attributed to a router", "", "", routers.unattributedRevenue(), "", "", "");
        }

        String name = "analytics_" + safe(q.companyCode() == null ? "all" : q.companyCode())
                + (q.routerId() == null ? "" : "_router-" + q.routerId())
                + "_" + q.from() + (q.singleDay() ? "" : "_" + q.to()) + ".csv";
        return new File(name, csv.toString());
    }

    private static String safe(String value) {
        return value.replaceAll("[^A-Za-z0-9-]", "-");
    }

    /** RFC 4180 rows: every cell quoted, quotes doubled, CRLF line ends. */
    static final class Csv {
        private final StringBuilder out = new StringBuilder("﻿"); // BOM: Excel reads UTF-8

        void row(Object... cells) {
            for (int i = 0; i < cells.length; i++) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(cell(cells[i]));
            }
            out.append("\r\n");
        }

        void blank() {
            out.append("\r\n");
        }

        /**
         * A text cell that starts like a formula (router and package names are typed by
         * people) is prefixed with an apostrophe so a spreadsheet shows it and never runs it.
         */
        static String cell(Object value) {
            String text = value == null ? "" : String.valueOf(value);
            if (!(value instanceof Number) && !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0
                    && !text.matches("-?\\d+(\\.\\d+)?")) {
                text = "'" + text;
            }
            return '"' + text.replace("\"", "\"\"") + '"';
        }

        @Override
        public String toString() {
            return out.toString();
        }
    }
}
