package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.enums.PppoePaymentStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PppoePaymentRepository extends JpaRepository<PppoePayment, UUID> {
    Optional<PppoePayment> findByMpesaReceipt(String mpesaReceipt);

    /**
     * receipt -> tenant_id for a batch of receipts, as ONE query.
     *
     * pppoe_payments has no company column and its account/subscription relations are LAZY,
     * so deriving the owner by navigating the entity costs a query per row and can throw
     * LazyInitializationException outside a transaction. tenant_id is the column the tenancy
     * migrations already populate (V2026093003 parent_links, from pppoe_subscriptions), so
     * read it directly rather than re-deriving it.
     *
     * Native on purpose: no entity in this codebase maps tenant_id -- it is maintained by
     * database triggers (trg_sync_tenant / trg_inherit_tenant) so that triggers, not the
     * persistence layer, stay the single writer.
     *
     * Returns Object[]{mpesa_receipt, tenant_id}; tenant_id may be NULL for a payment the
     * backfill could not attribute.
     */
    @Query(value = """
            SELECT p.mpesa_receipt, p.tenant_id
              FROM pppoe_payments p
             WHERE p.mpesa_receipt IN (:receipts)
            """, nativeQuery = true)
    List<Object[]> findTenantIdsByReceiptsIn(@Param("receipts") Collection<String> receipts);

    /**
     * payment id -> company CODE for a batch of payments, resolved through tenant_id.
     *
     * The reporting layer compares company CODES (varchar), not tenant UUIDs, so this is
     * the join the reconciliation sweep needs. A payment whose tenant_id does not resolve is
     * simply absent from the result, which is how the caller detects an unattributable
     * payment instead of guessing an owner for it.
     */
    @Query(value = """
            SELECT p.id, c.code
              FROM pppoe_payments p
              JOIN companies c ON c.id = p.tenant_id
             WHERE p.id IN (:ids)
            """, nativeQuery = true)
    List<Object[]> findCompanyCodesByIdIn(@Param("ids") Collection<UUID> ids);

    Optional<PppoePayment> findByCheckoutRequestId(String checkoutRequestId);

    /**
     * Locks the payment row until the transaction ends and returns its committed status.
     * Native on purpose: it reads the row itself, not an entity already loaded in this request.
     */
    @Query(value = "SELECT status FROM pppoe_payments WHERE checkout_request_id = :crid FOR UPDATE", nativeQuery = true)
    Optional<String> lockStatusByCheckoutRequestId(@Param("crid") String checkoutRequestId);

    /** One company's payments in {@code status} created before {@code before}, oldest first: the stuck-payment sweep. */
    List<PppoePayment> findByStatusAndTenantIdAndCreatedAtBeforeOrderByCreatedAtAsc(PppoePaymentStatus status, UUID tenantId, LocalDateTime before);

    /**
     * FAILED only while the row is still PENDING. A conditional update, never a save of a loaded
     * snapshot: a callback may have settled the row since it was read, and COMPLETED must never
     * regress to FAILED. Returns 0 when it had already left PENDING.
     */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE PppoePayment p
               SET p.status = com.ikonex.ibs_api.customer.enums.PppoePaymentStatus.FAILED,
                   p.updatedAt = :now
             WHERE p.id = :id
               AND p.status = com.ikonex.ibs_api.customer.enums.PppoePaymentStatus.PENDING
            """)
    int markFailedIfPending(@Param("id") UUID id, @Param("now") LocalDateTime now);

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

    // ---- one company's figures (dashboards of company staff, or SYSADMIN inside a company) ----

    @Query("""
            SELECT COALESCE(SUM(p.amount), 0)
            FROM PppoePayment p
            WHERE p.tenantId = :tenantId
            AND p.status = :status
            AND p.createdAt BETWEEN :start AND :end
            """)
    BigDecimal sumAmountForTenant(@Param("tenantId") UUID tenantId,
                                  @Param("status") PppoePaymentStatus status,
                                  @Param("start") LocalDateTime start,
                                  @Param("end") LocalDateTime end);

    long countByTenantIdAndStatusAndCreatedAtBetween(UUID tenantId, PppoePaymentStatus status,
                                                     LocalDateTime start, LocalDateTime end);

    @Query("""
            SELECT p.status, COUNT(p)
            FROM PppoePayment p
            WHERE p.tenantId = :tenantId
            AND p.createdAt BETWEEN :start AND :end
            GROUP BY p.status
            """)
    List<Object[]> countGroupedByStatusForTenant(@Param("tenantId") UUID tenantId,
                                                 @Param("start") LocalDateTime start,
                                                 @Param("end") LocalDateTime end);

    @Query("""
            SELECT p.customerId, COALESCE(SUM(p.amount), 0)
            FROM PppoePayment p
            WHERE p.tenantId = :tenantId
            AND p.status = com.ikonex.ibs_api.customer.enums.PppoePaymentStatus.COMPLETED
            AND p.createdAt BETWEEN :start AND :end
            GROUP BY p.customerId
            ORDER BY COALESCE(SUM(p.amount), 0) DESC
            """)
    List<Object[]> findTopCustomersByCompletedPaymentsForTenant(@Param("tenantId") UUID tenantId,
                                                                @Param("start") LocalDateTime start,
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
