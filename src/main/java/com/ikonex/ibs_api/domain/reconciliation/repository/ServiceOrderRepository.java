package com.ikonex.ibs_api.domain.reconciliation.repository;

import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ServiceOrderRepository extends JpaRepository<ServiceOrder, UUID> {

    Optional<ServiceOrder> findByOrderNumber(String orderNumber);

    List<ServiceOrder> findByCustomerId(Long customerId);

    List<ServiceOrder> findByStatus(com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrderStatus status);

    List<ServiceOrder> findByCompanyId(UUID companyId);
}
