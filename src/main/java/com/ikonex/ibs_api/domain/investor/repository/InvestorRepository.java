package com.ikonex.ibs_api.domain.investor.repository;

import com.ikonex.ibs_api.domain.investor.entity.Investor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface InvestorRepository extends JpaRepository<Investor, UUID> {

    /** Names are unique among investors; a company's own record (kind COMPANY) may share one. */
    boolean existsByKindAndLegalNameIgnoreCase(String kind, String legalName);

    boolean existsByKindAndLegalNameIgnoreCaseAndIdNot(String kind, String legalName, UUID id);

    boolean existsByIdAndStatus(UUID id, String status);
}
