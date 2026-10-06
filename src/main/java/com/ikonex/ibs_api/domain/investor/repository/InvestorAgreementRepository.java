package com.ikonex.ibs_api.domain.investor.repository;

import com.ikonex.ibs_api.domain.investor.entity.InvestorAgreement;
import com.ikonex.ibs_api.domain.investor.entity.AgreementStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InvestorAgreementRepository extends JpaRepository<InvestorAgreement, UUID> {

    Optional<InvestorAgreement> findByAgreementCode(String agreementCode);

    List<InvestorAgreement> findByCompanyIdAndInvestorIdAndStatus(UUID companyId, UUID investorId, AgreementStatus status);

    List<InvestorAgreement> findByInvestorIdAndStatus(UUID investorId, AgreementStatus status);

    boolean existsByInvestorId(UUID investorId);

    List<InvestorAgreement> findByInvestorIdOrderByCreatedAtDesc(UUID investorId);

    List<InvestorAgreement> findByCompanyIdAndStatus(UUID companyId, AgreementStatus status);
}
