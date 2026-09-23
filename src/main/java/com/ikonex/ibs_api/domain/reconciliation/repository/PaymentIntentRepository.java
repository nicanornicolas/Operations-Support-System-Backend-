package com.ikonex.ibs_api.domain.reconciliation.repository;

import com.ikonex.ibs_api.domain.reconciliation.entity.PaymentIntent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PaymentIntentRepository extends JpaRepository<PaymentIntent, UUID> {

    Optional<PaymentIntent> findByCheckoutRequestId(String checkoutRequestId);

    List<PaymentIntent> findByCheckoutRequestIdIn(Collection<String> checkoutRequestIds);

    List<PaymentIntent> findByServiceOrderId(UUID serviceOrderId);

    List<PaymentIntent> findByStatus(com.ikonex.ibs_api.domain.reconciliation.entity.PaymentIntentStatus status);

    List<PaymentIntent> findByCompanyId(UUID companyId);
}
