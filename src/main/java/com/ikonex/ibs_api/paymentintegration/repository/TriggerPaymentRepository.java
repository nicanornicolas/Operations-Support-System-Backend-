package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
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

    /**
     * True while an M-Pesa prompt sent to this number since {@code since} has not been
     * answered yet. M-Pesa cannot show a second prompt on a phone that still shows one.
     */
    default boolean existsUnansweredPromptFor(String phone, java.time.LocalDateTime since) {
        return existsByCustomerNumberAndIssuccessfullFalseAndStatusInAndDatecreatedAfter(
                phone, List.of("INITIATING", "PENDING", "PENDING_USER_PIN"), since);
    }

    boolean existsByCustomerNumberAndIssuccessfullFalseAndStatusInAndDatecreatedAfter(
            String customerNumber, java.util.Collection<String> statuses, java.time.LocalDateTime since);

    /** The latest payment attempt made for a hotspot session. */
    Optional<TriggerPayment> findFirstBySessionIdOrderByUpdatedAtDesc(Long sessionId);

    Optional<TriggerPayment> findByTransactionReference(String transactionReference);

    Optional<TriggerPayment> findByMpesaReceipt(String mpesaReceipt);

    /**
     * Marks a payment failed only if it has not settled. Returns 0 when a callback
     * settled it first, so a stale reconciliation result can never regress SETTLED.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE TriggerPayment tp
            SET tp.issuccessfull = false, tp.status = :status, tp.updatedAt = :now
            WHERE tp.id = :id AND (tp.issuccessfull IS NULL OR tp.issuccessfull = false)
            """)
    int markFailedIfNotSettled(@Param("id") UUID id, @Param("status") String status, @Param("now") LocalDateTime now);

    /** Sets the checkout ids once; 0 when the row already has one or does not exist. */
    @Modifying
    @Transactional
    @Query("""
            UPDATE TriggerPayment tp
            SET tp.checkoutRequestId = :checkoutRequestId, tp.merchantRequestId = :merchantRequestId,
                tp.status = :status, tp.updatedAt = :now
            WHERE tp.id = :id AND tp.checkoutRequestId IS NULL
            """)
    int attachCheckoutRequestId(@Param("id") UUID id, @Param("checkoutRequestId") String checkoutRequestId,
                                @Param("merchantRequestId") String merchantRequestId,
                                @Param("status") String status, @Param("now") LocalDateTime now);

    /**
     * Marks a hotspot STK push as accepted, ONLY while the payment is still in the state it
     * was created in ({@code INITIATING}, written by
     * {@code HotspotSessionService.prepareHotspotPayment}).
     *
     * Replaces a whole-entity {@code save()} that read the row, mutated two fields and wrote
     * every column back. That shape loses updates: if a settlement callback commits between
     * the read and the write, the save reverts {@code status} and {@code issuccessfull} to
     * their stale values while the {@code account_postings} insert -- committed separately --
     * survives. The result is a payment with a ledger posting that still reads
     * {@code PENDING_USER_PIN}: money is real, the report says it was never collected, and
     * the reconciliation queries (which key on {@code issuccessfull}) cannot see it either way.
     *
     * Guarding on {@code status}, not {@code issuccessfull}, for two reasons:
     * {@code issuccessfull = false} also matches FAILED (written by
     * {@link #markFailedIfNotSettled}), so a late failure callback would be reverted to
     * PENDING_USER_PIN; and guarding on {@code checkout_request_id IS NULL} would skip the
     * status write entirely once {@link #attachCheckoutRequestId} had already run, leaving
     * the row stuck in INITIATING.
     *
     * {@code COALESCE} keeps an existing checkout id rather than overwriting it, because
     * {@link #attachCheckoutRequestId} may have written it first.
     *
     * Returns 0 when the payment already settled or failed -- the normal outcome when the
     * callback wins the race, and not an error.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE TriggerPayment tp
               SET tp.checkoutRequestId = COALESCE(tp.checkoutRequestId, :checkoutRequestId),
                   tp.status = 'PENDING_USER_PIN',
                   tp.updatedAt = :now
             WHERE tp.id = :id
               AND tp.status IN ('INITIATING')
            """)
    int markStkAcceptedIfInitiating(@Param("id") UUID id,
                                    @Param("checkoutRequestId") String checkoutRequestId,
                                    @Param("now") LocalDateTime now);

    /** Updates status only while the payment is unsettled and has no checkout id (TV initiation outcome). */
    @Modifying
    @Transactional
    @Query("""
            UPDATE TriggerPayment tp SET tp.status = :status, tp.updatedAt = :now
            WHERE tp.id = :id AND tp.checkoutRequestId IS NULL
              AND (tp.issuccessfull IS NULL OR tp.issuccessfull = false)
            """)
    int setInitiationOutcome(@Param("id") UUID id, @Param("status") String status, @Param("now") LocalDateTime now);

    /** Operator note on an unsettled payment without checkout id (orphan-match review). */
    @Modifying
    @Transactional
    @Query("""
            UPDATE TriggerPayment tp SET tp.provisioningLastError = :note
            WHERE tp.id = :id AND tp.checkoutRequestId IS NULL
              AND (tp.issuccessfull IS NULL OR tp.issuccessfull = false)
            """)
    int flagForReview(@Param("id") UUID id, @Param("note") String note);

    /** Open (unsettled, not failed, recent) payment references for one device. */
    @Query(value = """
            SELECT transaction_reference FROM trigger_payments
            WHERE mac_address = :mac
              AND issuccessfull IS NOT TRUE
              AND status IN ('INITIATING', 'PENDING', 'PENDING_USER_PIN', 'INITIATION_UNKNOWN')
              AND datecreated >= :since
            ORDER BY datecreated DESC
            """, nativeQuery = true)
    List<String> findOpenReferencesByMac(@Param("mac") String mac, @Param("since") LocalDateTime since);

    /** Open payment references prompting one payer phone. */
    @Query(value = """
            SELECT transaction_reference FROM trigger_payments
            WHERE customer_number = :phone
              AND issuccessfull IS NOT TRUE
              AND status IN ('INITIATING', 'PENDING', 'PENDING_USER_PIN', 'INITIATION_UNKNOWN')
              AND datecreated >= :since
            ORDER BY datecreated DESC
            """, nativeQuery = true)
    List<String> findOpenReferencesByPayer(@Param("phone") String phone, @Param("since") LocalDateTime since);

    /** TV initiations whose STK outcome is unknown and that were never linked to a checkout id. */
    List<TriggerPayment> findByStatusAndCheckoutRequestIdIsNullAndDatecreatedAfter(String status, LocalDateTime after);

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
            SELECT COALESCE(SUM(np.price), 0)
            FROM trigger_payments tp
            JOIN net_packages np ON np.idxno = tp.package_id
            WHERE tp.tenant_id = :tenantId
            AND tp.issuccessfull = TRUE
            AND tp.datecreated BETWEEN :start AND :end
            """, nativeQuery = true)
    BigDecimal sumSuccessfulRevenueForTenant(@Param("tenantId") UUID tenantId,
                                             @Param("start") LocalDateTime start,
                                             @Param("end") LocalDateTime end);

    @Query(value = """
            SELECT COUNT(*)
            FROM trigger_payments tp
            WHERE tp.tenant_id = :tenantId
            AND tp.issuccessfull = :successful
            AND tp.datecreated BETWEEN :start AND :end
            """, nativeQuery = true)
    long countBySuccessForTenant(@Param("tenantId") UUID tenantId,
                                 @Param("successful") boolean successful,
                                 @Param("start") LocalDateTime start,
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
