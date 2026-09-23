package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TriggerPaymentRepository extends JpaRepository<TriggerPayment, UUID> {

    Optional<TriggerPayment> findById(UUID id);

    List<TriggerPayment> findByDatecreatedBetween(LocalDateTime start, LocalDateTime end);

    Optional<TriggerPayment> findByCheckoutRequestId(String checkoutRequestId);

    Optional<TriggerPayment> findByTransactionReference(String transactionReference);

    Optional<TriggerPayment> findByMpesaReceipt(String mpesaReceipt);

    List<TriggerPayment> findByIssuccessfullTrueAndDatecreatedBetween(LocalDateTime start, LocalDateTime end);

    @Query(value = """
            SELECT * FROM trigger_payments
            WHERE (issuccessfull = FALSE OR issuccessfull IS NULL)
            AND customer_number LIKE CONCAT('%', :phoneLast9)
            ORDER BY datecreated ASC
            LIMIT 1
            """, nativeQuery = true)
    Optional<TriggerPayment> findOldestUnsuccessfulByPhoneLast9(@Param("phoneLast9") String phoneLast9);


    @Query(value = """
            SELECT * FROM trigger_payments
            WHERE (:paymentmode IS NULL OR LOWER(paymentmode) = LOWER(CAST(:paymentmode AS VARCHAR)))
            AND   (:issuccessfull IS NULL OR issuccessfull = CAST(:issuccessfull AS BOOLEAN))
            """, nativeQuery = true)
    List<TriggerPayment> findByFilters(
            @Param("paymentmode") String paymentmode,
            @Param("issuccessfull") Boolean issuccessfull
    );

    @Query(value = """
            SELECT COALESCE(SUM(np.price), 0)
            FROM trigger_payments tp
            JOIN net_packages np ON np.idxno = tp.package_id
            WHERE tp.issuccessfull = TRUE
            AND tp.datecreated BETWEEN :start AND :end
            """, nativeQuery = true)
    BigDecimal sumSuccessfulRevenueBetween(@Param("start") LocalDateTime start,
                                           @Param("end") LocalDateTime end);

    @Query(value = """
            SELECT COUNT(*)
            FROM trigger_payments tp
            WHERE tp.issuccessfull = :successful
            AND tp.datecreated BETWEEN :start AND :end
            """, nativeQuery = true)
    long countBySuccessAndDatecreatedBetween(@Param("successful") boolean successful,
                                               @Param("start") LocalDateTime start,
                                               @Param("end") LocalDateTime end);

    @Query(value = """
            SELECT COALESCE(np.package_category, 'HOTSPOT') AS category, COALESCE(SUM(np.price), 0) AS total
            FROM trigger_payments tp
            JOIN net_packages np ON np.idxno = tp.package_id
            WHERE tp.issuccessfull = TRUE
            AND tp.datecreated BETWEEN :start AND :end
            GROUP BY COALESCE(np.package_category, 'HOTSPOT')
            """, nativeQuery = true)
    List<Object[]> revenueByPackageCategoryBetween(@Param("start") LocalDateTime start,
                                                   @Param("end") LocalDateTime end);

   

    List<TriggerPayment> findByStatusInAndDatecreatedBefore(List<String> statuses, LocalDateTime cutoff);

    @Query(value = """
            SELECT * FROM trigger_payments 
            WHERE status IN :statuses 
            AND datecreated >= :startTime 
            AND datecreated <= :endTime
            """, nativeQuery = true)
    List<TriggerPayment> findPendingPaymentsInTimeWindow(
            @Param("statuses") List<String> statuses,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime);

    List<TriggerPayment> findByCustomerIdAndDatecreatedBetween(UUID customerId, LocalDateTime start, LocalDateTime end);

    @Query("""
            SELECT tp FROM TriggerPayment tp 
            WHERE (:crid IS NOT NULL AND tp.checkoutRequestId = :crid)
               OR (:receipt IS NOT NULL AND tp.mpesaReceipt = :receipt)
            ORDER BY tp.datecreated DESC
            """)
    Optional<TriggerPayment> findByTransactionIdentifiers(
            @Param("crid") String checkoutRequestId,
            @Param("receipt") String mpesaReceipt
    );
}




/*
package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface TriggerPaymentRepository extends JpaRepository<TriggerPayment, Integer> {

    @Query(value = """
            SELECT * FROM trigger_payments
            WHERE (:paymentmode IS NULL OR LOWER(paymentmode) = LOWER(CAST(:paymentmode AS VARCHAR)))
            AND   (:issuccessfull IS NULL OR issuccessfull = CAST(:issuccessfull AS BOOLEAN))
            """, nativeQuery = true)
    List<TriggerPayment> findByFilters(
            @Param("paymentmode") String paymentmode,
            @Param("issuccessfull") Boolean issuccessfull
    );
}

*/
