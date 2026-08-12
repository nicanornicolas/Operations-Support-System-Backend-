package com.ikonex.ibs_api.domain.company.repository;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PaymentAccountRepository extends JpaRepository<PaymentAccount, UUID> {

    Optional<PaymentAccount> findByShortCodeAndIsActiveTrue(String shortCode);

    Optional<PaymentAccount> findByCompanyIdAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(UUID companyId, String accountType);

    List<PaymentAccount> findByCompanyIdAndIsActiveTrue(UUID companyId);

    Optional<PaymentAccount> findByCompanyCodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(String companyCode, String accountType);
}
