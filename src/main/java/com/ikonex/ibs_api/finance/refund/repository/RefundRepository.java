package com.ikonex.ibs_api.finance.refund.repository;

import com.ikonex.ibs_api.finance.refund.entity.Refund;
import com.ikonex.ibs_api.finance.refund.enums.RefundStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface RefundRepository extends JpaRepository<Refund, UUID>, JpaSpecificationExecutor<Refund> {
    List<Refund> findByCustomerIdAndStatusAndCreatedAtBetween(UUID customerId, RefundStatus status, LocalDateTime start, LocalDateTime end);
}
