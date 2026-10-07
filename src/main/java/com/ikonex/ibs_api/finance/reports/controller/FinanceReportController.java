package com.ikonex.ibs_api.finance.reports.controller;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.finance.reports.dto.BalanceSheetReport;
import com.ikonex.ibs_api.finance.reports.dto.CashFlowReport;
import com.ikonex.ibs_api.finance.reports.dto.FundsFlowSummaryResponse;
import com.ikonex.ibs_api.finance.reports.dto.ProfitLossReport;
import com.ikonex.ibs_api.finance.reports.service.FinanceReportService;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/v1/finance/reports")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03')")
public class FinanceReportController {

    private final FinanceReportService reportService;

    @GetMapping("/profit-loss")
    @RequiresPermission(menu = "REPORTS_INCOME")
    public ResponseEntity<ProfitLossReport> getProfitLoss(
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate) {
        log.info("REST request to get Profit & Loss report");
        LocalDateTime effectiveEnd = endDate != null ? endDate : BusinessTime.nowEat();
        LocalDateTime effectiveStart = startDate != null ? startDate : effectiveEnd.minusDays(30);
        ProfitLossReport report = reportService.generateProfitLoss(companyId, effectiveStart, effectiveEnd);
        return ResponseEntity.ok(report);
    }

    @GetMapping("/balance-sheet")
    @RequiresPermission(menu = "REPORTS")
    public ResponseEntity<BalanceSheetReport> getBalanceSheet(
            @RequestParam(required = false) String companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime asOfDate) {
        log.info("REST request to get Balance Sheet report");
        BalanceSheetReport report = reportService.generateBalanceSheet(companyId, asOfDate);
        return ResponseEntity.ok(report);
    }

    @GetMapping("/cash-flow")
    @RequiresPermission(menu = "REPORTS")
    public ResponseEntity<CashFlowReport> getCashFlow(
            @RequestParam(required = false) String companyId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate) {
        log.info("REST request to get Cash Flow report");
        LocalDateTime effectiveEnd = endDate != null ? endDate : BusinessTime.nowEat();
        LocalDateTime effectiveStart = startDate != null ? startDate : effectiveEnd.minusDays(30);
        CashFlowReport report = reportService.generateCashFlow(companyId, effectiveStart, effectiveEnd);
        return ResponseEntity.ok(report);
    }

    @GetMapping("/funds-flow")
    @RequiresPermission(menu = "REPORTS")
    public ResponseEntity<FundsFlowSummaryResponse> getSystemFundsFlow(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        log.info("REST request to get system-wide funds flow");
        FundsFlowSummaryResponse response = reportService.getFundsFlowSummary(null, null, startDate, endDate);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/company-funds-flow")
    @RequiresPermission(menu = "REPORTS")
    public ResponseEntity<FundsFlowSummaryResponse> getCompanyFundsFlow(
            @RequestParam String companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        log.info("REST request to get company funds flow for company: {}", companyId);
        FundsFlowSummaryResponse response = reportService.getFundsFlowSummary(companyId, null, startDate, endDate);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/station-funds-flow")
    @RequiresPermission(menu = "REPORTS")
    public ResponseEntity<FundsFlowSummaryResponse> getStationFundsFlow(
            @RequestParam String stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        log.info("REST request to get station funds flow for station: {}", stationId);
        FundsFlowSummaryResponse response = reportService.getFundsFlowSummary(null, stationId, startDate, endDate);
        return ResponseEntity.ok(response);
    }
}
