package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.PppoePayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PppoePaymentRepository extends JpaRepository<PppoePayment, UUID> {
    Optional<PppoePayment> findByMpesaReceipt(String mpesaReceipt);
}
