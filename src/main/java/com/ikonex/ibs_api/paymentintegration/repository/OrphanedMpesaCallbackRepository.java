package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.OrphanedMpesaCallback;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrphanedMpesaCallbackRepository extends JpaRepository<OrphanedMpesaCallback, Long> {
    boolean existsByCheckoutRequestId(String checkoutRequestId);

    /** Callbacks in one match state received after {@code after} (e.g. AUTO_LINKED, to resume settlement). */
    java.util.List<OrphanedMpesaCallback> findByMatchStateAndReceivedAtAfter(String matchState, java.time.LocalDateTime after);

    /** Unmatched successful callbacks for one payer and exact amount inside a time window. */
    @org.springframework.data.jpa.repository.Query("""
            SELECT o FROM OrphanedMpesaCallback o
            WHERE o.resultCode = 0
              AND o.matchState IS NULL
              AND o.payerPhone = :phone
              AND o.amount = :amount
              AND o.receivedAt >= :from AND o.receivedAt <= :to
            ORDER BY o.receivedAt ASC
            """)
    java.util.List<OrphanedMpesaCallback> findUnmatchedSuccess(
            @org.springframework.data.repository.query.Param("phone") String phone,
            @org.springframework.data.repository.query.Param("amount") java.math.BigDecimal amount,
            @org.springframework.data.repository.query.Param("from") java.time.LocalDateTime from,
            @org.springframework.data.repository.query.Param("to") java.time.LocalDateTime to);
}
