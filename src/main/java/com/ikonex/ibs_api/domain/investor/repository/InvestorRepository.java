package com.ikonex.ibs_api.domain.investor.repository;

import com.ikonex.ibs_api.domain.investor.entity.Investor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface InvestorRepository extends JpaRepository<Investor, UUID> {

    boolean existsByLegalNameIgnoreCase(String legalName);

    boolean existsByLegalNameIgnoreCaseAndIdNot(String legalName, UUID id);

    boolean existsByIdAndStatus(UUID id, String status);
}
