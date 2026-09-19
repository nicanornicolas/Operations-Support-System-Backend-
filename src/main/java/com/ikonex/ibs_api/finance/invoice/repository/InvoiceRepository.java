package com.ikonex.ibs_api.finance.invoice.repository;

import com.ikonex.ibs_api.finance.invoice.entity.Invoice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InvoiceRepository extends JpaRepository<Invoice, Long>, JpaSpecificationExecutor<Invoice> {

    Optional<Invoice> findBySubscriptionIdAndDueDate(UUID subscriptionId, LocalDate dueDate);

    List<Invoice> findByDueDate(LocalDate dueDate);

    boolean existsBySubscriptionIdAndDueDate(UUID subscriptionId, LocalDate dueDate);

    List<Invoice> findByCompanyIdAndStatusOrderByDueDateAsc(String companyId, String status);

    Optional<Invoice> findByInvoiceNumber(String invoiceNumber);
}