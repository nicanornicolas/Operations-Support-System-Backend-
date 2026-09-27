package com.ikonex.ibs_api.finance.voucher.repository;

import com.ikonex.ibs_api.finance.voucher.entity.VoucherBatch;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Repository
public interface VoucherBatchRepository extends JpaRepository<VoucherBatch, UUID>, JpaSpecificationExecutor<VoucherBatch> {

    List<VoucherBatch> findByCompanyIdOrderByCreatedAtDesc(String companyId, Pageable pageable);

    @Query("SELECT COALESCE(SUM(v.totalValue), 0) FROM VoucherBatch v WHERE v.companyId = :companyId AND v.status = 'ACTIVE'")
    BigDecimal sumTotalValueByCompanyId(@Param("companyId") String companyId);

    long countByCompanyId(String companyId);

    boolean existsByBatchNumber(String batchNumber);

    boolean existsByCompanyIdAndPackageIdAndQuantityAndUnitPriceAndCreatedByUsernameAndCreatedAtAfter(
            String companyId, Long packageId, Integer quantity, BigDecimal unitPrice, String createdByUsername,
            java.time.LocalDateTime createdAfter);

    /** [batch count, voucher count, total value] of ACTIVE batches; companyId null = all tenants. */
    @Query("""
            SELECT COUNT(v), COALESCE(SUM(v.quantity), 0), COALESCE(SUM(v.totalValue), 0)
            FROM VoucherBatch v
            WHERE v.status = 'ACTIVE' AND (:companyId IS NULL OR v.companyId = :companyId)
            """)
    Object[] summarizeActive(@Param("companyId") String companyId);
}