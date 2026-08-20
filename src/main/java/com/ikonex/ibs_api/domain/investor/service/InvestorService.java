package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.domain.investor.dto.InvestorRevenueSummaryResponse;
import com.ikonex.ibs_api.domain.investor.dto.RouterAttributionItem;
import com.ikonex.ibs_api.domain.investor.entity.AgreementStatus;
import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;
import com.ikonex.ibs_api.domain.investor.repository.InvestorAgreementRepository;
import com.ikonex.ibs_api.domain.investor.repository.InvestorBillingSnapshotRepository;
import com.ikonex.ibs_api.domain.investor.repository.RouterOwnershipHistoryRepository;
import com.ikonex.ibs_api.finance.coa.entity.AccountPosting;
import com.ikonex.ibs_api.finance.coa.repository.AccountPostingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class InvestorService {

    private final AccountPostingRepository accountPostingRepository;
    private final InvestorAgreementRepository investorAgreementRepository;
    private final InvestorBillingSnapshotRepository investorBillingSnapshotRepository;
    private final RouterOwnershipHistoryRepository routerOwnershipHistoryRepository;

    private static final BigDecimal HOTSPOT_MAINTENANCE_RATE = new BigDecimal("0.03");
    private static final BigDecimal PPPOE_MAINTENANCE_FEE = new BigDecimal("25.00");

    public InvestorRevenueSummaryResponse getRevenueSummary(UUID investorId, YearMonth targetMonth) {
        log.info("Calculating revenue summary for investor: {} for period: {}", investorId, targetMonth);

        List<AccountPosting> postings = accountPostingRepository.findByInvestorIdAndOccurredAtBetween(
                investorId,
                targetMonth.atDay(1).atStartOfDay(),
                targetMonth.atEndOfMonth().atTime(23, 59, 59)
        );

        BigDecimal hotspotGrossRevenue = calculateRevenueByServiceType(postings, "HOTSPOT");
        BigDecimal pppoeGrossRevenue = calculateRevenueByServiceType(postings, "PPPOE");
        BigDecimal totalGrossRevenue = hotspotGrossRevenue.add(pppoeGrossRevenue);

        BigDecimal hotspotMaintenanceFee = hotspotGrossRevenue.multiply(HOTSPOT_MAINTENANCE_RATE);
        Integer activePppoeSubscribers = getActivePppoeSubscriberCount(investorId, targetMonth);
        BigDecimal pppoeMaintenanceFee = PPPOE_MAINTENANCE_FEE.multiply(new BigDecimal(activePppoeSubscribers));
        BigDecimal totalMaintenanceDue = hotspotMaintenanceFee.add(pppoeMaintenanceFee);

        BigDecimal netInvestorPayout = totalGrossRevenue.subtract(totalMaintenanceDue);

        List<RouterAttributionItem> routerBreakdown = getRouterAttribution(investorId, targetMonth);

        return new InvestorRevenueSummaryResponse(
                investorId,
                targetMonth,
                totalGrossRevenue,
                hotspotGrossRevenue,
                hotspotMaintenanceFee,
                activePppoeSubscribers,
                pppoeMaintenanceFee,
                totalMaintenanceDue,
                netInvestorPayout,
                routerBreakdown
        );
    }

    public List<InvestorAgreement> getAgreements(UUID investorId) {
        log.info("Fetching agreements for investor: {}", investorId);
        return investorAgreementRepository.findByInvestorIdAndStatus(investorId, AgreementStatus.ACTIVE);
    }

    public List<InvestorBillingSnapshot> getBillingSnapshots(UUID investorId) {
        log.info("Fetching billing snapshots for investor: {}", investorId);
        return investorBillingSnapshotRepository.findByInvestorIdOrderByPeriodYearMonthDesc(investorId);
    }

    private BigDecimal calculateRevenueByServiceType(List<AccountPosting> postings, String serviceType) {
        return postings.stream()
                .filter(p -> serviceType.equals(p.getServiceType()))
                .filter(p -> p.getAmount().compareTo(BigDecimal.ZERO) > 0)
                .map(AccountPosting::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Integer getActivePppoeSubscriberCount(UUID investorId, YearMonth targetMonth) {
        List<AccountPosting> pppoePostings = accountPostingRepository.findByInvestorIdAndOccurredAtBetween(
                investorId,
                targetMonth.atDay(1).atStartOfDay(),
                targetMonth.atEndOfMonth().atTime(23, 59, 59)
        );
        long uniqueCustomers = pppoePostings.stream()
                .filter(p -> "PPPOE".equals(p.getServiceType()))
                .filter(p -> p.getCustomerId() != null)
                .map(AccountPosting::getCustomerId)
                .distinct()
                .count();
        return (int) uniqueCustomers;
    }

    private List<RouterAttributionItem> getRouterAttribution(UUID investorId, YearMonth targetMonth) {
        List<Object[]> results = accountPostingRepository.findRevenueByRouterAndInvestor(
                investorId,
                targetMonth.atDay(1).atStartOfDay(),
                targetMonth.atEndOfMonth().atTime(23, 59, 59)
        );

        List<RouterAttributionItem> items = new ArrayList<>();
        for (Object[] result : results) {
            Long routerId = (Long) result[0];
            String routerName = (String) result[1];
            String stationName = (String) result[2];
            BigDecimal hotspotRevenue = (BigDecimal) result[3];
            Integer pppoeSubscribers = ((Number) result[4]).intValue();
            BigDecimal totalAttributedRevenue = (BigDecimal) result[5];

            items.add(new RouterAttributionItem(
                    UUID.randomUUID(),
                    routerName,
                    stationName,
                    hotspotRevenue,
                    pppoeSubscribers,
                    totalAttributedRevenue
            ));
        }
        return items;
    }
}
