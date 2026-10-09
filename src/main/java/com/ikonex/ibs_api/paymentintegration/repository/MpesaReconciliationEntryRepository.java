package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.MpesaReconciliationEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MpesaReconciliationEntryRepository extends JpaRepository<MpesaReconciliationEntry, UUID> {
    List<MpesaReconciliationEntry> findByReconciliationDate(LocalDate reconciliationDate);

    List<MpesaReconciliationEntry> findByReconciliationDateAndCompanyId(LocalDate reconciliationDate, String companyId);
    Optional<MpesaReconciliationEntry> findByReconciliationDateAndReceiptNo(LocalDate reconciliationDate, String receiptNo);
}
