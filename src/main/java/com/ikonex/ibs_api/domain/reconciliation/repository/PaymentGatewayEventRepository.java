package com.ikonex.ibs_api.domain.reconciliation.repository;

import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentGatewayEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PaymentGatewayEventRepository extends JpaRepository<PaymentGatewayEvent, UUID> {

    Optional<PaymentGatewayEvent> findByCheckoutRequestId(String checkoutRequestId);

    Optional<PaymentGatewayEvent> findByReceiptNumber(String receiptNumber);

    List<PaymentGatewayEvent> findByReceiptNumberIn(Collection<String> receiptNumbers);

    List<PaymentGatewayEvent> findByProvider(String provider);

    List<PaymentGatewayEvent> findByReceivedAtBetween(LocalDateTime start, LocalDateTime end);
}
