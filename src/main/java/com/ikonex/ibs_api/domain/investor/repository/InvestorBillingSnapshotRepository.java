package com.ikonex.ibs_api.domain.investor.repository;

import com.ikonex.ibs_api.domain.investor.entity.InvestorBillingSnapshot;
import com.ikonex.ibs_api.domain.investor.entity.SnapshotStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InvestorBillingSnapshotRepository extends JpaRepository<InvestorBillingSnapshot, UUID> {

    Optional<InvestorBillingSnapshot> findByCompanyIdAndInvestorIdAndPeriodYearMonth(
            UUID companyId, UUID investorId, String periodYearMonth);

    List<InvestorBillingSnapshot> findByInvestorIdAndPeriodYearMonth(UUID investorId, String periodYearMonth);

    List<InvestorBillingSnapshot> findByCompanyIdAndPeriodYearMonthAndStatus(
            UUID companyId, String periodYearMonth, SnapshotStatus status);

    boolean existsByCompanyIdAndInvestorIdAndPeriodYearMonthAndStatus(
            UUID companyId, UUID investorId, String periodYearMonth, SnapshotStatus status);

    List<InvestorBillingSnapshot> findByInvestorIdOrderByPeriodYearMonthDesc(UUID investorId);

    boolean existsByAgreementIdAndPeriodYearMonth(UUID agreementId, String periodYearMonth);
}
