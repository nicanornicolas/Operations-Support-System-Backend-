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
    /** Everything already asked back from one payment, whatever its state. */
    @org.springframework.data.jpa.repository.Query(
            "select coalesce(sum(r.amount), 0) from Refund r where r.paymentType = :type and r.paymentId = :id")
    java.math.BigDecimal sumByPayment(@org.springframework.data.repository.query.Param("type") String type,
                                      @org.springframework.data.repository.query.Param("id") UUID id);

    List<Refund> findByCompanyIdIgnoreCaseOrderByCreatedAtDesc(String companyId);

    List<Refund> findAllByOrderByCreatedAtDesc();

    List<Refund> findByCustomerIdAndStatusAndCreatedAtBetween(UUID customerId, RefundStatus status, LocalDateTime start, LocalDateTime end);
}
