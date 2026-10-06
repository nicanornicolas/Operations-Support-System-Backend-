package com.ikonex.ibs_api.domain.investor.repository;

import com.ikonex.ibs_api.domain.investor.entity.RevenueShareRule;
import com.ikonex.ibs_api.domain.investor.entity.RevenueShareServiceType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface RevenueShareRuleRepository extends JpaRepository<RevenueShareRule, UUID> {

    List<RevenueShareRule> findByAgreementIdAndIsActiveTrue(UUID agreementId);

    List<RevenueShareRule> findByAgreementIdInAndIsActiveTrue(java.util.Collection<UUID> agreementIds);

    List<RevenueShareRule> findByAgreementIdAndServiceTypeAndIsActiveTrue(UUID agreementId, RevenueShareServiceType serviceType);
}
