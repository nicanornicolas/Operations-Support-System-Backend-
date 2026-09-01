package com.ikonex.ibs_api.finance.coa.repository;

import com.ikonex.ibs_api.finance.coa.entity.ChartOfAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ChartOfAccountRepository extends JpaRepository<ChartOfAccount, UUID> {
    Optional<ChartOfAccount> findByCode(String code);
    List<ChartOfAccount> findAllByIsActiveTrue();
}
