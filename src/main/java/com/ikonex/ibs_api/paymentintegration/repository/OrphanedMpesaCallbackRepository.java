package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.OrphanedMpesaCallback;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrphanedMpesaCallbackRepository extends JpaRepository<OrphanedMpesaCallback, Long> {
    boolean existsByCheckoutRequestId(String checkoutRequestId);
}
