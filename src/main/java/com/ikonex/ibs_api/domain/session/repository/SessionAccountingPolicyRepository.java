package com.ikonex.ibs_api.domain.session.repository;

import com.ikonex.ibs_api.domain.session.entity.SessionAccountingPolicy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.UUID;

@Repository
public interface SessionAccountingPolicyRepository extends JpaRepository<SessionAccountingPolicy, UUID> {
    List<SessionAccountingPolicy> findByCompanyIdAndIsActiveTrue(String companyId);
    List<SessionAccountingPolicy> findByStationIdAndIsActiveTrue(String stationId);
}
