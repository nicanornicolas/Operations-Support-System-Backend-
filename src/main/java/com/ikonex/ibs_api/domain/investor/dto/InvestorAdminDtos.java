package com.ikonex.ibs_api.domain.investor.dto;

import com.ikonex.ibs_api.domain.investor.entity.CalculationBasis;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Requests and responses of the investor register (set-up side, not the investor's own screens). */
public final class InvestorAdminDtos {

    private InvestorAdminDtos() {
    }

    public record InvestorRequest(
            @NotBlank @Size(max = 160) String legalName,
            @Size(max = 120) String contactName,
            @Size(max = 30) String phone,
            @Email @Size(max = 160) String email,
            String notes,
            /** ACTIVE or RETIRED; ignored on create. */
            String status) {
    }

    public record CompanyLinkRequest(String companyCode) {
    }

    public record RuleRequest(
            @NotNull RevenueShareServiceType serviceType,
            @NotNull CalculationBasis calculationBasis,
            @NotNull @DecimalMin("0") BigDecimal rateValue) {
    }

    public record AgreementRequest(
            String companyCode,
            @NotBlank @Size(max = 120) String name,
            @NotNull LocalDate effectiveStartDate,
            LocalDate effectiveEndDate,
            @Valid List<RuleRequest> rules,
            /** Routers of the company the investor owns under this agreement from its start date; may be empty. */
            List<Long> routerIds) {
    }

    public record AgreementUpdateRequest(
            @Size(max = 120) String name,
            LocalDate effectiveEndDate,
            /** TERMINATED ends the agreement; ACTIVE is the only other value. */
            String status) {
    }

    public record RulesRequest(@NotNull @Valid List<RuleRequest> rules) {
    }

    public record AssignRouterRequest(
            @NotNull Long routerId,
            @NotNull UUID agreementId,
            /** When the investor's ownership starts; now when left out. */
            LocalDateTime startDate,
            String notes) {
    }

    public record EndAssignmentRequest(LocalDateTime endDate) {
    }

    public record RunBillingRequest(@NotBlank String period) {
    }

    // ---- responses ----

    public record CompanyLink(String companyCode, String companyName, String status, LocalDate since) {
    }

    public record RuleView(UUID id, String serviceType, String calculationBasis, BigDecimal rateValue, String currency) {
    }

    public record AgreementView(UUID id, String agreementCode, String companyCode, String companyName,
                                UUID investorId, String name, LocalDate effectiveStartDate,
                                LocalDate effectiveEndDate, String status, List<RuleView> rules) {
    }

    public record AssignmentView(UUID id, Long routerId, String routerName, String stationName,
                                 String companyCode, String companyName, UUID investorId, String investorCode,
                                 String investorName, UUID agreementId, String agreementCode,
                                 LocalDateTime startDate, LocalDateTime endDate, String notes) {
    }

    public record AccountView(Long userId, String username, String fullName, boolean active) {
    }

    public record InvestorSummary(UUID id, String code, String legalName, String contactName, String phone,
                                  String email, String status, List<CompanyLink> companies,
                                  int agreementCount, int routerCount, int accountCount, Fees fees,
                                  MonthFees month) {
    }

    /**
     * One statement month of an investor (only when the list is asked for a month): what its
     * routers took in, what that month's statements charged, how much of it payments have
     * covered (oldest month first), what is left of it, and its standing. {@code statement} is
     * false when no statement was made for the investor that month.
     */
    public record MonthFees(String month, boolean statement, java.math.BigDecimal hotspotRevenue,
                            int pppoeCustomers, java.math.BigDecimal charged, java.math.BigDecimal paid,
                            java.math.BigDecimal outstanding, String standing, java.time.LocalDate dueDate,
                            java.time.LocalDate suspendDate) {
    }

    /**
     * What the investor owes the platform, from issued statements and recorded payments (all
     * time, within the company the list is narrowed to): the totals, the worst standing of its
     * agreements, the earliest unpaid due and suspension days, and each agreement still owing.
     */
    public record Fees(java.math.BigDecimal charged, java.math.BigDecimal paid, java.math.BigDecimal outstanding,
                       String standing, java.time.LocalDate nextDueDate, java.time.LocalDate suspendDate,
                       List<OwingAgreement> owing) {
        public static final Fees NONE = new Fees(java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO,
                java.math.BigDecimal.ZERO, "GOOD", null, null, List.of());
    }

    public record OwingAgreement(UUID agreementId, String agreementCode, String companyCode, String companyName,
                                 java.math.BigDecimal outstanding, java.time.LocalDate dueDate, String standing) {
    }

    public record InvestorDetail(UUID id, String code, String legalName, String contactName, String phone,
                                 String email, String notes, String status, List<CompanyLink> companies,
                                 List<AgreementView> agreements, List<AssignmentView> routers,
                                 List<AccountView> accounts) {
    }

    /** One line of the picker used when an account is linked to an investor. */
    public record InvestorParty(UUID investorId, String code, String legalName, List<String> agreements,
                                List<String> usernames) {
    }

    public record BillingRunResult(String period, int agreements, int statementsCreated) {
    }
}
