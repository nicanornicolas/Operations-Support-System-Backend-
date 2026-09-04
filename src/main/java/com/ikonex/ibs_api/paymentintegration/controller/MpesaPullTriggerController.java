package com.ikonex.ibs_api.paymentintegration.controller;

import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.paymentintegration.service.DarajaReconciliationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/payments/mpesa/pull")
@RequiredArgsConstructor
@Tag(name = "M-Pesa Daraja Pull", description = "Manual trigger for the Daraja PullTransactions reconciliation and auto-heal sweep")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02')")
public class MpesaPullTriggerController {

    private final DarajaReconciliationService darajaReconciliationService;

    @PostMapping("/trigger")
    @Operation(summary = "Run the Daraja PullTransactions sweep for a target date (auto-heals orphaned intents best-effort)")
    public ResponseEntity<?> triggerPull(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDate) {
        LocalDate day = targetDate != null ? targetDate : BusinessTime.nowEat().toLocalDate();
        DarajaReconciliationService.ReconciliationSummary summary = darajaReconciliationService.reconcileWindow(day);
        return ResponseFactory.success("Daraja PullTransactions sweep completed", Map.of(
                "targetDate", day,
                "healedCount", summary.autoHealedCount(),
                "summary", summary
        ));
    }
}