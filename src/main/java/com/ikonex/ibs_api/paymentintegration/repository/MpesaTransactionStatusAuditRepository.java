package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.MpesaTransactionStatusAudit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MpesaTransactionStatusAuditRepository extends JpaRepository<MpesaTransactionStatusAudit, UUID> {
    List<MpesaTransactionStatusAudit> findByReceiptNoOrCheckoutRequestIdOrderByCreatedAtDesc(String receiptNo, String checkoutRequestId);
}
