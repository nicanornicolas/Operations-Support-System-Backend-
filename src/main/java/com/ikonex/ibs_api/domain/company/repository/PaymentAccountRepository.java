package com.ikonex.ibs_api.domain.company.repository;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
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

    List<PaymentAccount> findByIsActiveTrue();

    /** Who already uses this paybill / till number (one company per active short code). */
    List<PaymentAccount> findByProviderAndShortCodeAndIsActiveTrue(String provider, String shortCode);

    Optional<PaymentAccount> findByIdAndCompany_Id(UUID id, UUID companyId);

    /**
     * Active accounts that are not registered for Daraja Transaction Pull, i.e. the
     * startup validator's "still needs an operator" set. NULL status (never attempted)
     * and FAILED are both included on purpose: NULL is a fresh tenant the retry should
     * pick up, FAILED is one that needs a human.
     */
    @Query("""
            SELECT a FROM PaymentAccount a
            WHERE a.isActive = true
              AND (a.pullRegistrationStatus IS NULL OR a.pullRegistrationStatus <> 'REGISTERED')
            """)
    List<PaymentAccount> findByIsActiveTrueAndPullRegistrationStatusNotRegistered();
}
