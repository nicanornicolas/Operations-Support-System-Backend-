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
}