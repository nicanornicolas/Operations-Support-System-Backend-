package com.ikonex.ibs_api.domain.company.repository;

import com.ikonex.ibs_api.domain.company.entity.Company;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CompanyRepository extends JpaRepository<Company, UUID> {
    Optional<Company> findByCode(String code);
    Optional<Company> findByAliasIgnoreCase(String alias);
    Optional<Company> findBySubdomainIgnoreCase(String subdomain);
    Optional<Company> findByCustomDomainIgnoreCase(String customDomain);
    boolean existsByCode(String code);
    List<Company> findByIsActiveTrue();
}
