package com.ikonex.ibs_api.domain.investor.scheduler;

import com.ikonex.ibs_api.domain.investor.entity.AgreementStatus;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareRule;
import com.ikonex.ibs_api.domain.investor.entity.SnapshotStatus;
import com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository;
import com.ikonex.ibs_api.domain.investor.repository.InvestorBillingSnapshotRepository;
import com.ikonex.ibs_api.domain.investor.repository.RevenueShareRuleRepository;
import com.ikonex.ibs_api.domain.investor.service.InvestorChargeEngine;
import com.ikonex.ibs_api.domain.investor.service.RevenueAllocationEngine;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.finance.coa.dto.FinancialDimensions;
import com.ikonex.ibs_api.finance.coa.service.AccountingService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class InvestorBillingScheduler {

    private static final String EXPENSE_ACCOUNT_HOTSPOT = "7110";
    private static final String EXPENSE_ACCOUNT_PPPOE = "7120";
    private static final String LIABILITY_ACCOUNT = "2300";

    private final InvestorAgreementRepository agreementRepository;
    private final RevenueShareRuleRepository ruleRepository;
    private final InvestorBillingSnapshotRepository snapshotRepository;
    private final RevenueAllocationEngine allocationEngine;
    private final InvestorChargeEngine chargeEngine;
    private final AccountingService accountingService;
    private final JdbcTemplate jdbcTemplate;
    private final CompanyRepository companyRepository;
    private final TenantRunner tenantRunner;
    private final TransactionTemplate transactionTemplate;

    @Scheduled(cron = "0 0 1 1 * *")
    public void runMonthEndBilling() {
        YearMonth previousMonth = YearMonth.now().minusMonths(1);
        log.info("Starting month-end billing for period: {}", previousMonth);

        List<InvestorAgreement> activeAgreements = agreementRepository.findAll().stream()
                .filter(a -> a.getStatus() == AgreementStatus.ACTIVE)
                .filter(a -> isAgreementEffectiveInPeriod(a, previousMonth))
                .toList();

        log.info("Found {} active agreements for period {}", activeAgreements.size(), previousMonth);

        // each agreement is billed under its own company, in its own transaction: the
        // snapshot and its postings are saved together or not at all
        tenantRunner.forEachByTenantId("job:investor-billing", activeAgreements, InvestorAgreement::getCompanyId,
                agreement -> {
                    try {
                        transactionTemplate.executeWithoutResult(status -> processAgreement(agreement, previousMonth));
                    } catch (Exception e) {
                        log.error("Failed to process agreement {}: {}", agreement.getAgreementCode(), e.getMessage(), e);
                    }
                });

        log.info("Month-end billing completed for period: {}", previousMonth);
    }

    private boolean isAgreementEffectiveInPeriod(InvestorAgreement agreement, YearMonth period) {
        LocalDate periodStart = period.atDay(1);
        LocalDate periodEnd = period.atEndOfMonth();

        if (agreement.getEffectiveStartDate().isAfter(periodEnd)) {
            return false;
        }

        if (agreement.getEffectiveEndDate() != null && agreement.getEffectiveEndDate().isBefore(periodStart)) {
            return false;
        }

        return true;
    }

    private void processAgreement(InvestorAgreement agreement, YearMonth period) {
        String periodStr = period.format(DateTimeFormatter.ofPattern("yyyy-MM"));
        UUID companyId = agreement.getCompanyId();
        UUID investorId = agreement.getInvestorId();

        if (snapshotRepository.existsByCompanyIdAndInvestorIdAndPeriodYearMonthAndStatus(
                companyId, investorId, periodStr, SnapshotStatus.FINALIZED)) {
            log.info("Snapshot already finalized for agreement {}, period {}. Skipping.", agreement.getAgreementCode(), periodStr);
            return;
        }

        BigDecimal hotspotGrossRevenue = queryHotspotGrossRevenue(companyId, investorId, period);
        int activePppoeSubscribers = queryActivePppoeSubscribers(investorId, period);

        List<RevenueShareRule> hotspotRules = ruleRepository.findByAgreementIdAndServiceTypeAndIsActiveTrue(
                agreement.getId(), com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType.HOTSPOT);
        List<RevenueShareRule> pppoeRules = ruleRepository.findByAgreementIdAndServiceTypeAndIsActiveTrue(
                agreement.getId(), com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType.PPPOE);

        BigDecimal hotspotMaintenanceFee = chargeEngine.calculateMaintenanceFee(hotspotRules, hotspotGrossRevenue, 0);
        BigDecimal pppoeMaintenanceFee = chargeEngine.calculateMaintenanceFee(pppoeRules, BigDecimal.ZERO, activePppoeSubscribers);
        BigDecimal totalMaintenanceDue = hotspotMaintenanceFee.add(pppoeMaintenanceFee);

        InvestorBillingSnapshot snapshot = buildSnapshot(agreement, periodStr, hotspotGrossRevenue,
                hotspotMaintenanceFee, activePppoeSubscribers, pppoeMaintenanceFee, totalMaintenanceDue);

        snapshotRepository.save(snapshot);
        log.info("Created billing snapshot {} for agreement {}", snapshot.getSnapshotNumber(), agreement.getAgreementCode());

        if (totalMaintenanceDue.compareTo(BigDecimal.ZERO) > 0) {
            postAccountingEntries(snapshot, agreement, hotspotMaintenanceFee, pppoeMaintenanceFee);
        }
    }

    private BigDecimal queryHotspotGrossRevenue(UUID companyId, UUID investorId, YearMonth period) {
        LocalDateTime start = period.atDay(1).atStartOfDay();
        LocalDateTime end = period.atEndOfMonth().atTime(23, 59, 59);

        String sql = """
                SELECT COALESCE(ABS(SUM(amount)), 0)
                FROM account_postings
                WHERE company_id = ?
                  AND investor_id = ?
                  AND service_type = 'HOTSPOT'
                  AND account_code IN ('4100', '4110', '4120', '4130', 'HOTSPOT_REVENUE')
                  AND occurred_at BETWEEN ? AND ?
                """;

        return jdbcTemplate.queryForObject(sql, BigDecimal.class, companyId, investorId, start, end);
    }

    private int queryActivePppoeSubscribers(UUID investorId, YearMonth asOfDate) {
        LocalDateTime endOfMonth = asOfDate.atEndOfMonth().atTime(23, 59, 59);

        String sql = """
                SELECT COUNT(DISTINCT ps.id)
                FROM router_ownership_history roh
                JOIN pppoe_accounts pa ON pa.network_device_id = roh.router_id
                JOIN pppoe_subscriptions ps ON ps.account_id = pa.id
                WHERE roh.investor_id = ?
                  AND ps.status = 'ACTIVE'
                  AND ps.start_date <= ?
                  AND (ps.expiry_date >= ? OR ps.expiry_date IS NULL)
                  AND roh.start_date <= ?
                  AND (roh.end_date IS NULL OR roh.end_date >= ?)
                """;

        return jdbcTemplate.queryForObject(sql, Integer.class, investorId, endOfMonth, endOfMonth, endOfMonth, endOfMonth);
    }

    private InvestorBillingSnapshot buildSnapshot(InvestorAgreement agreement, String periodStr,
                                                  BigDecimal hotspotGrossRevenue,
                                                  BigDecimal hotspotMaintenanceFee,
                                                  int activePppoeSubscribers,
                                                  BigDecimal pppoeMaintenanceFee,
                                                  BigDecimal totalMaintenanceDue) {
        String snapshotNumber = "SNAP-" + agreement.getAgreementCode() + "-" + periodStr;

        return InvestorBillingSnapshot.builder()
                .snapshotNumber(snapshotNumber)
                .companyId(agreement.getCompanyId())
                .investorId(agreement.getInvestorId())
                .periodYearMonth(periodStr)
                .hotspotGrossRevenue(hotspotGrossRevenue)
                .hotspotMaintenanceFee(hotspotMaintenanceFee)
                .activePppoeSubscribers(activePppoeSubscribers)
                .pppoeMaintenanceFee(pppoeMaintenanceFee)
                .totalMaintenanceDue(totalMaintenanceDue)
                .status(SnapshotStatus.DRAFT)
                .build();
    }

    private void postAccountingEntries(InvestorBillingSnapshot snapshot, InvestorAgreement agreement,
                                        BigDecimal hotspotFee, BigDecimal pppoeFee) {
        UUID transactionId = snapshot.getId();
        String sourceType = "INVESTOR_BILLING";

        String companyCode = companyRepository.findById(snapshot.getCompanyId())
            .map(Company::getCode)
            .orElse(snapshot.getCompanyId().toString());
        
        FinancialDimensions dimensions = FinancialDimensions.builder()
                .companyId(companyCode)
                .investorId(snapshot.getInvestorId())
                .serviceType(null)
                .build();

        if (hotspotFee.compareTo(BigDecimal.ZERO) > 0) {
            accountingService.postInvestorLiability(transactionId, sourceType, hotspotFee,
                    dimensions, EXPENSE_ACCOUNT_HOTSPOT, LIABILITY_ACCOUNT);
        }

        if (pppoeFee.compareTo(BigDecimal.ZERO) > 0) {
            accountingService.postInvestorLiability(transactionId, sourceType, pppoeFee,
                    dimensions, EXPENSE_ACCOUNT_PPPOE, LIABILITY_ACCOUNT);
        }

        log.info("Posted accounting entries for snapshot {}", snapshot.getSnapshotNumber());
    }
}
