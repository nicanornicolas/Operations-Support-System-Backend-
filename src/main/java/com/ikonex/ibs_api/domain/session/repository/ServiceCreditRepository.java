package com.ikonex.ibs_api.domain.session.repository;

import com.ikonex.ibs_api.domain.session.entity.ServiceCredit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.UUID;

@Repository
public interface ServiceCreditRepository extends JpaRepository<ServiceCredit, UUID> {
    List<ServiceCredit> findByCustomerId(UUID customerId);
    List<ServiceCredit> findByCompanyIdAndAppliedFalse(String companyId);
    List<ServiceCredit> findByOutageId(UUID outageId);
}
