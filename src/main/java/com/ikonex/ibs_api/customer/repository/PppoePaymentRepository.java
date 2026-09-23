package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PppoePaymentRepository extends JpaRepository<PppoePayment, UUID> {
    Optional<PppoePayment> findByMpesaReceipt(String mpesaReceipt);

    Optional<PppoePayment> findByCheckoutRequestId(String checkoutRequestId);

    List<PppoePayment> findByCreatedAtBetween(LocalDateTime start, LocalDateTime end);

    List<PppoePayment> findByStatusAndCreatedAtBetween(PppoePaymentStatus status, LocalDateTime start, LocalDateTime end);

    List<PppoePayment> findByCustomerIdAndCreatedAtBetween(UUID customerId, LocalDateTime start, LocalDateTime end);

    List<PppoePayment> findByCustomerIdxnoAndIsActiveTrueOrderByCreatedAtDesc(Long customerIdxno);

    @Query("""
            SELECT COALESCE(SUM(p.amount), 0)
            FROM PppoePayment p
            WHERE p.status = :status
            AND p.createdAt BETWEEN :start AND :end
            """)
    BigDecimal sumAmountByStatusAndCreatedAtBetween(@Param("status") PppoePaymentStatus status,
                                                    @Param("start") LocalDateTime start,
                                                    @Param("end") LocalDateTime end);

    @Query("""
            SELECT COUNT(p)
            FROM PppoePayment p
            WHERE p.status = :status
            AND p.createdAt BETWEEN :start AND :end
            """)
    long countByStatusAndCreatedAtBetween(@Param("status") PppoePaymentStatus status,
                                          @Param("start") LocalDateTime start,
                                          @Param("end") LocalDateTime end);

    @Query("""
            SELECT p.status, COUNT(p)
            FROM PppoePayment p
            WHERE p.createdAt BETWEEN :start AND :end
            GROUP BY p.status
            """)
    List<Object[]> countGroupedByStatus(@Param("start") LocalDateTime start,
                                        @Param("end") LocalDateTime end);

    @Query("""
            SELECT p.customerId, COALESCE(SUM(p.amount), 0)
            FROM PppoePayment p
            WHERE p.status = com.ikonex.ibs_api.customer.enums.PppoePaymentStatus.COMPLETED
            AND p.createdAt BETWEEN :start AND :end
            GROUP BY p.customerId
            ORDER BY COALESCE(SUM(p.amount), 0) DESC
            """)
    List<Object[]> findTopCustomersByCompletedPayments(@Param("start") LocalDateTime start,
                                                       @Param("end") LocalDateTime end,
                                                       Pageable pageable);

    @Query("""
            SELECT pp FROM PppoePayment pp 
            WHERE (:crid IS NOT NULL AND pp.checkoutRequestId = :crid)
               OR (:receipt IS NOT NULL AND pp.mpesaReceipt = :receipt)
            ORDER BY pp.createdAt DESC
            """)
    Optional<PppoePayment> findByTransactionIdentifiers(
            @Param("crid") String checkoutRequestId,
            @Param("receipt") String mpesaReceipt
    );
}
