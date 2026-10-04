package com.ikonex.ibs_api.domain.investor.dto;

import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** Read projection of {@link InvestorBillingSnapshot} — platform-admin-only. */
public record InvestorBillingSnapshotView(
        UUID id,
        String snapshotNumber,
        UUID companyId,
        UUID investorId,
        String periodYearMonth,
        BigDecimal hotspotGrossRevenue,
        BigDecimal hotspotMaintenanceFee,
        Integer activePppoeSubscribers,
        BigDecimal pppoeMaintenanceFee,
        BigDecimal totalMaintenanceDue,
        String status,
        LocalDateTime finalizedAt,
        LocalDateTime createdAt
) {
    public static InvestorBillingSnapshotView from(InvestorBillingSnapshot s) {
        return new InvestorBillingSnapshotView(
                s.getId(), s.getSnapshotNumber(), s.getCompanyId(), s.getInvestorId(), s.getPeriodYearMonth(),
                s.getHotspotGrossRevenue(), s.getHotspotMaintenanceFee(), s.getActivePppoeSubscribers(),
                s.getPppoeMaintenanceFee(), s.getTotalMaintenanceDue(),
                s.getStatus() != null ? s.getStatus().name() : null, s.getFinalizedAt(), s.getCreatedAt());
    }
}
