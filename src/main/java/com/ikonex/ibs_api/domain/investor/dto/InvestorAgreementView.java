package com.ikonex.ibs_api.domain.investor.dto;

import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/** Read projection of {@link InvestorAgreement} — platform-admin-only, never serialise the entity. */
public record InvestorAgreementView(
        UUID id,
        String agreementCode,
        UUID companyId,
        UUID investorId,
        String name,
        LocalDate effectiveStartDate,
        LocalDate effectiveEndDate,
        String status,
        LocalDateTime createdAt
) {
    public static InvestorAgreementView from(InvestorAgreement a) {
        return new InvestorAgreementView(
                a.getId(), a.getAgreementCode(), a.getCompanyId(), a.getInvestorId(), a.getName(),
                a.getEffectiveStartDate(), a.getEffectiveEndDate(),
                a.getStatus() != null ? a.getStatus().name() : null, a.getCreatedAt());
    }
}
