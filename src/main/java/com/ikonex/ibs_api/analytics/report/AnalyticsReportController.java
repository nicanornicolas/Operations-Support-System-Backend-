package com.ikonex.ibs_api.analytics.report;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.analytics.report.AnalyticsReport.*;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * The analytics report, one endpoint per page section so each loads (and fails) on its
 * own. Every endpoint takes the same filters:
 * <ul>
 *   <li>{@code period}: DAILY, WEEKLY, MONTHLY (default), YEARLY, LAST_YEAR; or</li>
 *   <li>{@code from} and optional {@code to} (YYYY-MM-DD, at most 366 days, not after today);</li>
 *   <li>{@code routerId}: one router, omitted for all;</li>
 *   <li>{@code service}: ALL, HOTSPOT, PPPOE. It filters the payments trend only;</li>
 *   <li>{@code interval}: DAY, WEEK, MONTH for the charts of a range longer than a day;</li>
 *   <li>{@code companyId}: SYSADMIN only; everyone else reads their own company.</li>
 * </ul>
 * The resolved filters come back in {@code context}. The summary (eight KPIs and the
 * payments trend) is {@code GET /analytics/unified}.
 */
@RequiresPermission(menu = "nav-analytics")
@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
@Tag(name = "Analytics Report", description = "Period and router scoped analytics sections, targets and export")
@SecurityRequirement(name = "bearerAuth")
// finance (03) reads analytics, nothing more (owner decision 2026-10-12); writes are narrowed per action
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class AnalyticsReportController {

    private final AnalyticsQueryResolver resolver;
    private final AnalyticsReportService reportService;
    private final AnalyticsTargetService targetService;
    private final AnalyticsCsvExport csvExport;

    private AnalyticsQuery query(String companyId, String period, String from, String to, String routerId,
                                 String service, String interval) {
        return resolver.resolve(new AnalyticsQueryResolver.Params(companyId, period, from, to, routerId, service, interval));
    }

    @GetMapping("/revenue")
    @Operation(summary = "Revenue and billing panels",
            description = "Top packages and customers (6 rows), revenue mix, payment methods, failed M-Pesa prompts "
                    + "and payments by weekday and hour.")
    public ResponseEntity<ApiResponse<Revenue>> revenue(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String period,
            @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String routerId, @RequestParam(required = false) String service,
            @RequestParam(required = false) String interval) {
        return ResponseFactory.success("Revenue analytics loaded",
                reportService.revenue(query(companyId, period, from, to, routerId, service, interval)));
    }

    @GetMapping("/subscribers")
    @Operation(summary = "Subscriber panels",
            description = "New subscribers against the comparison dates, subscribers by type and by state (now), "
                    + "plans expiring in 7, 14 and 30 days, renewal rate and repeat buyers.")
    public ResponseEntity<ApiResponse<Subscribers>> subscribers(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String period,
            @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String routerId, @RequestParam(required = false) String service,
            @RequestParam(required = false) String interval) {
        return ResponseFactory.success("Subscriber analytics loaded",
                reportService.subscribers(query(companyId, period, from, to, routerId, service, interval)));
    }

    @GetMapping("/network")
    @Operation(summary = "Network panels",
            description = "Active sessions and data usage against the comparison dates, upload and download, usage "
                    + "by plan (8), top talkers (10), distinct users by weekday and hour, and router downtime.")
    public ResponseEntity<ApiResponse<Network>> network(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String period,
            @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String routerId, @RequestParam(required = false) String service,
            @RequestParam(required = false) String interval) {
        return ResponseFactory.success("Network analytics loaded",
                reportService.network(query(companyId, period, from, to, routerId, service, interval)));
    }

    @GetMapping("/routers")
    @Operation(summary = "Per-router performance",
            description = "One row per router in scope, also those with no activity: status, subscribers, revenue, "
                    + "sessions, data and share of revenue. Its routerId is what the routerId filter takes.")
    public ResponseEntity<ApiResponse<Routers>> routers(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String period,
            @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String routerId, @RequestParam(required = false) String service,
            @RequestParam(required = false) String interval) {
        return ResponseFactory.success("Router analytics loaded",
                reportService.routers(query(companyId, period, from, to, routerId, service, interval)));
    }

    @GetMapping("/router-options")
    @Operation(summary = "Routers the report can be narrowed to",
            description = "Every active router of the company with its last known status. routerId is the value "
                    + "of the routerId filter.")
    public ResponseEntity<ApiResponse<java.util.List<RouterOption>>> routerOptions(
            @RequestParam(required = false) String companyId) {
        return ResponseFactory.success("Analytics routers loaded",
                reportService.routerOptions(query(companyId, null, null, null, null, null, null)));
    }

    @GetMapping("/top-packages")
    @Operation(summary = "Top packages, up to 50", description = "limit 1 to 50 (default 50). Same filters as the page.")
    public ResponseEntity<ApiResponse<Ranking<RankedPackage>>> topPackages(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String period,
            @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String routerId,
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseFactory.success("Top packages loaded",
                reportService.topPackages(query(companyId, period, from, to, routerId, null, null), limit));
    }

    @GetMapping("/top-customers")
    @Operation(summary = "Top customers, up to 50",
            description = "limit 1 to 50 (default 50). Hotspot customers are listed by a masked phone number.")
    public ResponseEntity<ApiResponse<Ranking<RankedCustomer>>> topCustomers(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String period,
            @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String routerId,
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseFactory.success("Top customers loaded",
                reportService.topCustomers(query(companyId, period, from, to, routerId, null, null), limit));
    }

    @GetMapping("/targets")
    @Operation(summary = "Monthly targets and progress",
            description = "month as YYYY-MM (default: this month); routerId for one router's targets. Always returns "
                    + "REVENUE_COLLECTED and NEW_SUBSCRIBERS, with value null until a target is set.")
    public ResponseEntity<ApiResponse<Targets>> targets(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String month,
            @RequestParam(required = false) String routerId) {
        return ResponseFactory.success("Analytics targets loaded",
                targetService.targets(query(companyId, null, null, null, routerId, null, null), month));
    }

    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
    @PutMapping("/targets")
    @Operation(summary = "Set a monthly target",
            description = "Body: metric (REVENUE_COLLECTED or NEW_SUBSCRIBERS), value (0 or more; whole for "
                    + "subscribers), month (YYYY-MM, default this month, never a past month). routerId as a query "
                    + "parameter for one router. Sending the same target again replaces it. 409 COMPANY_REQUIRED "
                    + "when no company is selected.")
    public ResponseEntity<ApiResponse<Target>> setTarget(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String routerId,
            @RequestBody AnalyticsTargetService.SetTargetRequest request) {
        return ResponseFactory.success("Analytics target saved",
                targetService.setTarget(query(companyId, null, null, null, routerId, null, null), request));
    }

    @GetMapping(value = "/export.csv", produces = "text/csv")
    @Operation(summary = "Analytics as CSV",
            description = "The selected dates and router: filters, summary, payment methods, daily revenue, daily "
                    + "data usage and, for all routers, one row per router. The service filter is not applied. "
                    + "A failure is a JSON error response, never part of a file.")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) String companyId, @RequestParam(required = false) String period,
            @RequestParam(required = false) String from, @RequestParam(required = false) String to,
            @RequestParam(required = false) String routerId) {
        AnalyticsCsvExport.File file = csvExport.export(query(companyId, period, from, to, routerId, null, null));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.filename()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(file.content().getBytes(StandardCharsets.UTF_8));
    }
}
