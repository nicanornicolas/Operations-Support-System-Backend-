package com.ikonex.ibs_api.domain.company.repository;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PaymentAccountRepository extends JpaRepository<PaymentAccount, UUID> {

    Optional<PaymentAccount> findByShortCodeAndIsActiveTrue(String shortCode);

    Optional<PaymentAccount> findByCompany_IdAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(UUID companyId, PaymentAccountType accountType);

    List<PaymentAccount> findByCompany_IdAndIsActiveTrue(UUID companyId);

    List<PaymentAccount> findByCompany_IdOrderByAccountType(UUID companyId);

    Optional<PaymentAccount> findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
            String companyCode, PaymentAccountType accountType);
}
