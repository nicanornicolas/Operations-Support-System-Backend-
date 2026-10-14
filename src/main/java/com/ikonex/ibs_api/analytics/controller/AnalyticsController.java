package com.ikonex.ibs_api.analytics.controller;

import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.analytics.dto.PaymentAnalyticsSummary;
import com.ikonex.ibs_api.analytics.dto.PaymentTrendItem;
import com.ikonex.ibs_api.analytics.dto.ProfitAndLossResponse;
import com.ikonex.ibs_api.analytics.dto.ProfitAndLossTrendItem;
import com.ikonex.ibs_api.analytics.dto.TopCustomerPayment;
import com.ikonex.ibs_api.analytics.service.AnalyticsService;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RequiresPermission(menu = "nav-analytics")
@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
@Tag(name = "Analytics", description = "Payment and profit-and-loss analytics APIs")
@SecurityRequirement(name = "bearerAuth")
// finance (03) reads analytics, nothing more (owner decision 2026-10-12); writes are narrowed per action
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    @GetMapping("/payments/summary")
    @Operation(summary = "Get payments summary for a date range")
    public ResponseEntity<ApiResponse<PaymentAnalyticsSummary>> getPaymentsSummary(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return ResponseFactory.success("Payment summary retrieved successfully",
                analyticsService.getPaymentsSummary(startDate, endDate));
    }

    @GetMapping("/payments/trend")
    @Operation(summary = "Get payments trend by interval")
    public ResponseEntity<ApiResponse<List<PaymentTrendItem>>> getPaymentsTrend(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(defaultValue = "monthly") String interval) {
        return ResponseFactory.success("Payment trend retrieved successfully",
                analyticsService.getPaymentsTrend(startDate, endDate, interval));
    }

    @GetMapping("/payments/top-customers")
    @Operation(summary = "Get top customers by completed PPPoE payment total")
    public ResponseEntity<ApiResponse<List<TopCustomerPayment>>> getTopCustomersByPayment(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(defaultValue = "10") int limit) {
        return ResponseFactory.success("Top customers retrieved successfully",
                analyticsService.getTopCustomersByPayment(startDate, endDate, limit));
    }

    @GetMapping("/payments/by-status")
    @Operation(summary = "Get payment counts grouped by status")
    public ResponseEntity<ApiResponse<Map<String, Long>>> getPaymentsByStatus(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return ResponseFactory.success("Payment status totals retrieved successfully",
                analyticsService.getPaymentsByStatus(startDate, endDate));
    }

    @GetMapping("/profit-and-loss")
    @Operation(summary = "Get profit and loss statement for a date range")
    public ResponseEntity<ApiResponse<ProfitAndLossResponse>> getProfitAndLoss(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return ResponseFactory.success("Profit and loss retrieved successfully",
                analyticsService.getProfitAndLoss(startDate, endDate));
    }

    @GetMapping("/profit-and-loss/trend")
    @Operation(summary = "Get profit and loss trend for a year")
    public ResponseEntity<ApiResponse<List<ProfitAndLossTrendItem>>> getProfitAndLossTrend(
            @RequestParam int year,
            @RequestParam(defaultValue = "monthly") String interval) {
        return ResponseFactory.success("Profit and loss trend retrieved successfully",
                analyticsService.getProfitAndLossTrend(year, interval));
    }

    @GetMapping("/profit-and-loss/dashboard")
    @Operation(summary = "Get profit and loss dashboard widgets")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getProfitAndLossDashboard(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return ResponseFactory.success("Profit and loss dashboard retrieved successfully",
                analyticsService.getProfitAndLossDashboard(startDate, endDate));
    }
}
