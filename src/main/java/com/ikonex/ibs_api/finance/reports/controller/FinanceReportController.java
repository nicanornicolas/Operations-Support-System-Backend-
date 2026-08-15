package com.ikonex.ibs_api.finance.reports.controller;

import com.ikonex.ibs_api.finance.reports.dto.BalanceSheetReport;
import com.ikonex.ibs_api.finance.reports.dto.CashFlowReport;
import com.ikonex.ibs_api.finance.reports.dto.ProfitLossReport;
import com.ikonex.ibs_api.finance.reports.service.FinanceReportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/v1/finance/reports")
@RequiredArgsConstructor
@Slf4j
public class FinanceReportController {

    private final FinanceReportService reportService;

    @GetMapping("/profit-loss")
    public ResponseEntity<ProfitLossReport> getProfitLoss(
            @RequestParam(required = false) String companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate) {
        log.info("REST request to get Profit & Loss report");
        ProfitLossReport report = reportService.generateProfitLoss(companyId, startDate, endDate);
        return ResponseEntity.ok(report);
    }

    @GetMapping("/balance-sheet")
    public ResponseEntity<BalanceSheetReport> getBalanceSheet(
            @RequestParam(required = false) String companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime asOfDate) {
        log.info("REST request to get Balance Sheet report");
        BalanceSheetReport report = reportService.generateBalanceSheet(companyId, asOfDate);
        return ResponseEntity.ok(report);
    }

    @GetMapping("/cash-flow")
    public ResponseEntity<CashFlowReport> getCashFlow(
            @RequestParam(required = false) String companyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate) {
        log.info("REST request to get Cash Flow report");
        CashFlowReport report = reportService.generateCashFlow(companyId, startDate, endDate);
        return ResponseEntity.ok(report);
    }
}
