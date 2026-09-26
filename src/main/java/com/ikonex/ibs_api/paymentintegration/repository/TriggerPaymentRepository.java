package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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

    /** TV initiation dedupe backstop: idempotency_key holds the scoped key fingerprint (unique partial index). */
    Optional<TriggerPayment> findByIdempotencyKey(String idempotencyKey);

    /** Row lock that serializes TV provisioning between the settlement listener and the retry sweep. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT tp FROM TriggerPayment tp WHERE tp.id = :id")
    Optional<TriggerPayment> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Settled TV payments whose entitlement was never granted, settled inside the
     * retry window and still under the attempt cap. Independent of session_id: the
     * captive-portal TV flow has no hotspot session, only a MAC.
     */
    @Query(value = """
            SELECT tp.* FROM trigger_payments tp
            JOIN net_packages np ON np.idxno = tp.package_id
            WHERE tp.issuccessfull = TRUE
              AND tp.provisioned_at IS NULL
              AND tp.mac_address IS NOT NULL
              AND (UPPER(np.package_category) = 'TV' OR UPPER(np.service_type) = 'TV')
              AND COALESCE(tp.settled_at, tp.datecreated) >= :startTime
              AND COALESCE(tp.settled_at, tp.datecreated) <= :endTime
              AND COALESCE(tp.provisioning_attempts, 0) < :maxAttempts
            ORDER BY COALESCE(tp.settled_at, tp.datecreated) ASC
            """, nativeQuery = true)
    List<TriggerPayment> findTvPaymentsAwaitingProvisioning(@Param("startTime") LocalDateTime startTime,
                                                           @Param("endTime") LocalDateTime endTime,
                                                           @Param("maxAttempts") int maxAttempts);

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
