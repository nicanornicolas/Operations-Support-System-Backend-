package com.ikonex.ibs_api.finance.coa.repository;

import com.ikonex.ibs_api.finance.coa.entity.ChartOfAccount;
import com.ikonex.ibs_api.finance.coa.entity.CoaType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChartOfAccountRepository extends JpaRepository<ChartOfAccount, UUID> {
    Optional<ChartOfAccount> findByCode(String code);
    List<ChartOfAccount> findByTypeAndIsActiveTrue(CoaType type);
    List<ChartOfAccount> findByParentCode(String parentCode);
}
