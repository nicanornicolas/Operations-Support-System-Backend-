package com.ikonex.ibs_api.domain.investor.controller;

import com.ikonex.ibs_api.domain.investor.dto.InvestorRevenueSummaryResponse;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;
import com.ikonex.ibs_api.domain.investor.service.InvestorService;
import com.ikonex.ibs_api.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/investor")
@RequiredArgsConstructor
@Slf4j
public class InvestorController {

    private final InvestorService investorService;

    @GetMapping("/revenue")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','04')")
    public ResponseEntity<InvestorRevenueSummaryResponse> getRevenueSummary(
            @RequestParam(required = false) UUID investorId,
            @RequestParam(required = false) String period) {

        UUID effectiveInvestorId = investorId;
        if (effectiveInvestorId == null) {
            effectiveInvestorId = SecurityUtils.getCurrentUser().getInvestorScope();
        }

        if (effectiveInvestorId == null) {
            return ResponseEntity.badRequest().build();
        }

        YearMonth targetMonth = period != null ? YearMonth.parse(period) : YearMonth.now();

        log.info("Revenue summary requested for investor: {} period: {}", effectiveInvestorId, targetMonth);

        InvestorRevenueSummaryResponse response = investorService.getRevenueSummary(effectiveInvestorId, targetMonth);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/billing-snapshots")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','04')")
    public ResponseEntity<List<InvestorBillingSnapshot>> getBillingSnapshots(
            @RequestParam(required = false) UUID investorId) {

        UUID effectiveInvestorId = investorId;
        if (effectiveInvestorId == null) {
            effectiveInvestorId = SecurityUtils.getCurrentUser().getInvestorScope();
        }

        if (effectiveInvestorId == null) {
            return ResponseEntity.badRequest().build();
        }

        log.info("Billing snapshots requested for investor: {}", effectiveInvestorId);

        List<InvestorBillingSnapshot> snapshots = investorService.getBillingSnapshots(effectiveInvestorId);
        return ResponseEntity.ok(snapshots);
    }

    @GetMapping("/agreements")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','04')")
    public ResponseEntity<List<InvestorAgreement>> getAgreements(
            @RequestParam(required = false) UUID investorId) {

        UUID effectiveInvestorId = investorId;
        if (effectiveInvestorId == null) {
            effectiveInvestorId = SecurityUtils.getCurrentUser().getInvestorScope();
        }

        if (effectiveInvestorId == null) {
            return ResponseEntity.badRequest().build();
        }

        log.info("Agreements requested for investor: {}", effectiveInvestorId);

        List<InvestorAgreement> agreements = investorService.getAgreements(effectiveInvestorId);
        return ResponseEntity.ok(agreements);
    }
}
