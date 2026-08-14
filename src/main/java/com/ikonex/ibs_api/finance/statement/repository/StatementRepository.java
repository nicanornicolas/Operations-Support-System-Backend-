package com.ikonex.ibs_api.finance.statement.repository;

import com.ikonex.ibs_api.finance.statement.entity.Statement;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface StatementRepository extends JpaRepository<Statement, UUID>, JpaSpecificationExecutor<Statement> {
    Page<Statement> findByCustomerId(UUID customerId, Pageable pageable);
    Page<Statement> findByCustomerIdAndStationIdAndCompanyId(UUID customerId, String stationId, String companyId, Pageable pageable);
}
