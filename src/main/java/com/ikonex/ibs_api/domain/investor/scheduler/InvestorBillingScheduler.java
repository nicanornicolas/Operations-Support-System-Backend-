package com.ikonex.ibs_api.domain.investor.scheduler;

import com.ikonex.ibs_api.domain.investor.entity.AgreementStatus;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareRule;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType;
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
    private final com.ikonex.ibs_api.domain.platformfee.PlatformFeeService platformFeeService;
    private final com.ikonex.ibs_api.domain.platformfee.CompanyAgreementService companyAgreements;

    /** "Statement ready" email to the investor; absent in tests that build this by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.domain.investor.service.InvestorStatementNotice statementNotice;

    @Scheduled(cron = "0 0 1 1 * *")
    public void runMonthEndBilling() {
        YearMonth previousMonth = YearMonth.now().minusMonths(1);
        log.info("Starting month-end billing for period: {}", previousMonth);
        // every company is billed through its own standing agreement for what no investor holds
        companyAgreements.ensureAllQuietly();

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

    /**
     * Month-end statements of one company, on request. Runs inside the caller's own company
     * (a SYSADMIN has that company selected), so it never crosses companies.
     *
     * @return {agreements looked at, statements created}
     */
    public int[] runForCompany(UUID companyId, YearMonth period) {
        List<InvestorAgreement> agreements = agreementRepository
                .findByCompanyIdAndStatus(companyId, AgreementStatus.ACTIVE).stream()
                .filter(a -> isAgreementEffectiveInPeriod(a, period))
                .toList();
        int created = 0;
        for (InvestorAgreement agreement : agreements) {
            Boolean made = transactionTemplate.execute(status -> processAgreement(agreement, period));
            if (Boolean.TRUE.equals(made)) {
                created++;
            }
        }
        return new int[]{agreements.size(), created};
    }

    /** @return true when a statement was created, false when this agreement already has one for the month */
    private boolean processAgreement(InvestorAgreement agreement, YearMonth period) {
        String periodStr = period.format(DateTimeFormatter.ofPattern("yyyy-MM"));

        // one statement per agreement and month (also a database rule)
        if (snapshotRepository.existsByAgreementIdAndPeriodYearMonth(agreement.getId(), periodStr)) {
            log.info("Snapshot already exists for agreement {}, period {}. Skipping.", agreement.getAgreementCode(), periodStr);
            return false;
        }

        MonthFigures figures = monthFigures(agreement, period);
        BigDecimal hotspotGrossRevenue = figures.hotspotGross();
        int activePppoeSubscribers = figures.pppoePayers();
        BigDecimal hotspotMaintenanceFee = figures.hotspotFee();
        BigDecimal pppoeMaintenanceFee = figures.pppoeFee();
        BigDecimal totalMaintenanceDue = figures.totalFee();

        InvestorBillingSnapshot snapshot = buildSnapshot(agreement, periodStr, hotspotGrossRevenue,
                hotspotMaintenanceFee, activePppoeSubscribers, pppoeMaintenanceFee, totalMaintenanceDue);

        snapshotRepository.saveAndFlush(snapshot);   // written before the fee register refers to it
        log.info("Created billing snapshot {} for agreement {}", snapshot.getSnapshotNumber(), agreement.getAgreementCode());

        if (totalMaintenanceDue.compareTo(BigDecimal.ZERO) > 0) {
            postAccountingEntries(snapshot, agreement, hotspotMaintenanceFee, pppoeMaintenanceFee);
        }
        // the platform's own record of what this investor now owes, with its due and suspension dates
        platformFeeService.recordCharge(snapshot);
        // the investor is emailed that the statement is ready, with its figures (never throws)
        if (statementNotice != null) {
            statementNotice.announce(snapshot, agreement);
        }
        return true;
    }

    /** What one agreement's month-end statement charges for a month: its base and its fee. */
    public record MonthFigures(BigDecimal hotspotGross, int pppoePayers, BigDecimal hotspotFee, BigDecimal pppoeFee) {
        public BigDecimal totalFee() {
            return hotspotFee.add(pppoeFee);
        }
    }

    /**
     * The figures a statement for {@code period} carries, worked out now: the statement run
     * and the investor pages both use this, so a live figure and the bill cannot disagree.
     * Hotspot income includes TV; PPPoE is charged per customer who paid in the month.
     */
    public MonthFigures monthFigures(InvestorAgreement agreement, YearMonth period) {
        // a company's own standing agreement is charged on what no investor agreement holds
        boolean own = "COMPANY".equals(agreement.getKind());
        BigDecimal hotspotGrossRevenue = own ? queryUnheldHotspotRevenue(agreement, period)
                : queryHotspotGrossRevenue(agreement, period);
        int activePppoeSubscribers = own ? queryUnheldPppoePayers(agreement, period)
                : queryActivePppoeSubscribers(agreement, period);
        BigDecimal hotspotFee = chargeEngine.calculateMaintenanceFee(
                rulesFor(agreement, RevenueShareServiceType.HOTSPOT), hotspotGrossRevenue, 0);
        BigDecimal pppoeFee = chargeEngine.calculateMaintenanceFee(
                rulesFor(agreement, RevenueShareServiceType.PPPOE), BigDecimal.ZERO, activePppoeSubscribers);
        return new MonthFigures(hotspotGrossRevenue, activePppoeSubscribers, hotspotFee, pppoeFee);
    }

    /**
     * PPPoE customers who paid in the month, per router, on routers held under this investor
     * agreement when they paid: the statement's count, split by router.
     */
    public java.util.Map<Long, Integer> pppoePayersByRouter(InvestorAgreement agreement, YearMonth period) {
        LocalDateTime start = period.atDay(1).atStartOfDay();
        LocalDateTime end = period.plusMonths(1).atDay(1).atStartOfDay();
        java.util.Map<Long, Integer> byRouter = new java.util.HashMap<>();
        jdbcTemplate.query("""
                SELECT roh.router_id, COUNT(DISTINCT pa.id)
                FROM pppoe_payments pp
                JOIN pppoe_accounts pa ON pa.id = pp.account_id AND pa.tenant_id = pp.tenant_id
                JOIN router_ownership_history roh ON roh.router_id = pa.network_device_id AND roh.tenant_id = pp.tenant_id
                WHERE roh.agreement_id = ?
                  AND pp.tenant_id = ?
                  AND pp.status = 'COMPLETED'
                  AND COALESCE(pp.updated_at, pp.created_at) >= ?
                  AND COALESCE(pp.updated_at, pp.created_at) < ?
                  AND roh.start_date <= COALESCE(pp.updated_at, pp.created_at)
                  AND (roh.end_date IS NULL OR roh.end_date > COALESCE(pp.updated_at, pp.created_at))
                GROUP BY roh.router_id
                """, rs -> {
            byRouter.put(rs.getLong(1), rs.getInt(2));
        }, agreement.getId(), agreement.getCompanyId(), start, end);
        return byRouter;
    }

    private List<RevenueShareRule> rulesFor(InvestorAgreement agreement, RevenueShareServiceType serviceType) {
        return ruleRepository.findByAgreementIdAndServiceTypeAndIsActiveTrue(agreement.getId(), serviceType);
    }

    /**
     * Hotspot revenue the agreement's routers earned in the month: the revenue entries that
     * were stamped with this agreement when they were posted.
     */
    private BigDecimal queryHotspotGrossRevenue(InvestorAgreement agreement, YearMonth period) {
        LocalDateTime start = period.atDay(1).atStartOfDay();
        LocalDateTime end = period.plusMonths(1).atDay(1).atStartOfDay();

        String sql = """
                -- income is recorded as a credit (negative) and a refund as a debit (positive):
                -- the sum is income net of refunds, never below zero
                SELECT GREATEST(COALESCE(-SUM(amount), 0), 0)
                FROM account_postings
                WHERE tenant_id = ?
                  AND investor_agreement_id = ?
                  AND service_type IN ('HOTSPOT', 'TV')   -- hotspot income includes TV
                  AND account_code IN ('4100', '4110', '4120', '4130', 'HOTSPOT_REVENUE')
                  AND occurred_at >= ? AND occurred_at < ?
                """;

        return jdbcTemplate.queryForObject(sql, BigDecimal.class, agreement.getCompanyId(), agreement.getId(), start, end);
    }

    /**
     * PPPoE customers who PAID during the month on a router held under this agreement when
     * they paid. A customer who pays twice in the month counts once; one who did not pay is
     * not charged for (owner decision 2026-10-09).
     */
    private int queryActivePppoeSubscribers(InvestorAgreement agreement, YearMonth period) {
        LocalDateTime start = period.atDay(1).atStartOfDay();
        LocalDateTime end = period.plusMonths(1).atDay(1).atStartOfDay();

        String sql = """
                SELECT COUNT(DISTINCT pa.id)
                FROM pppoe_payments pp
                JOIN pppoe_accounts pa ON pa.id = pp.account_id AND pa.tenant_id = pp.tenant_id
                JOIN router_ownership_history roh ON roh.router_id = pa.network_device_id AND roh.tenant_id = pp.tenant_id
                WHERE roh.agreement_id = ?
                  AND pp.tenant_id = ?
                  AND pp.status = 'COMPLETED'
                  AND COALESCE(pp.updated_at, pp.created_at) >= ?
                  AND COALESCE(pp.updated_at, pp.created_at) < ?
                  AND roh.start_date <= COALESCE(pp.updated_at, pp.created_at)
                  AND (roh.end_date IS NULL OR roh.end_date > COALESCE(pp.updated_at, pp.created_at))
                """;

        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, agreement.getId(), agreement.getCompanyId(),
                start, end);
        return count == null ? 0 : count;
    }

    /** Hotspot income of the company in the month that was posted under no investor agreement. */
    private BigDecimal queryUnheldHotspotRevenue(InvestorAgreement agreement, YearMonth period) {
        LocalDateTime start = period.atDay(1).atStartOfDay();
        LocalDateTime end = period.plusMonths(1).atDay(1).atStartOfDay();
        return jdbcTemplate.queryForObject("""
                SELECT GREATEST(COALESCE(-SUM(amount), 0), 0)
                FROM account_postings
                WHERE tenant_id = ?
                  AND investor_agreement_id IS NULL
                  AND service_type IN ('HOTSPOT', 'TV')
                  AND account_code IN ('4100', '4110', '4120', '4130', 'HOTSPOT_REVENUE')
                  AND occurred_at >= ? AND occurred_at < ?
                """, BigDecimal.class, agreement.getCompanyId(), start, end);
    }

    /**
     * PPPoE customers who paid in the month on an account whose router no investor held when
     * they paid (or that has no router). Each customer counts once.
     */
    private int queryUnheldPppoePayers(InvestorAgreement agreement, YearMonth period) {
        LocalDateTime start = period.atDay(1).atStartOfDay();
        LocalDateTime end = period.plusMonths(1).atDay(1).atStartOfDay();
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(DISTINCT pa.id)
                FROM pppoe_payments pp
                JOIN pppoe_accounts pa ON pa.id = pp.account_id AND pa.tenant_id = pp.tenant_id
                WHERE pp.tenant_id = ?
                  AND pp.status = 'COMPLETED'
                  AND COALESCE(pp.updated_at, pp.created_at) >= ?
                  AND COALESCE(pp.updated_at, pp.created_at) < ?
                  AND NOT EXISTS (
                      SELECT 1 FROM router_ownership_history roh
                       WHERE roh.router_id = pa.network_device_id AND roh.tenant_id = pp.tenant_id
                         AND roh.start_date <= COALESCE(pp.updated_at, pp.created_at)
                         AND (roh.end_date IS NULL OR roh.end_date > COALESCE(pp.updated_at, pp.created_at)))
                """, Integer.class, agreement.getCompanyId(), start, end);
        return count == null ? 0 : count;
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
                .agreementId(agreement.getId())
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
                .investorAgreementId(agreement.getId())
                .serviceType(null)
                .build();

        accountingService.postInvestorFees(transactionId, sourceType, hotspotFee, pppoeFee, dimensions,
                EXPENSE_ACCOUNT_HOTSPOT, EXPENSE_ACCOUNT_PPPOE, LIABILITY_ACCOUNT);

        log.info("Posted accounting entries for snapshot {}", snapshot.getSnapshotNumber());
    }
}
