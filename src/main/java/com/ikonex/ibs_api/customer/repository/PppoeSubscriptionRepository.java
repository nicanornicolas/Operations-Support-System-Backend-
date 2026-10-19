package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PppoeSubscriptionRepository extends JpaRepository<PppoeSubscription, UUID> {
    List<PppoeSubscription> findByCustomerIdAndStatus(UUID customerId, PppoeSubscriptionStatus status);
    List<PppoeSubscription> findByAccount_IdAndStatus(UUID accountId, PppoeSubscriptionStatus status);
    List<PppoeSubscription> findByExpiryDateLessThanEqualAndStatus(LocalDate date, PppoeSubscriptionStatus status);
    List<PppoeSubscription> findByExpiryDateBetweenAndStatus(LocalDate start, LocalDate end, PppoeSubscriptionStatus status);
    List<PppoeSubscription> findByExpiryDateAndStatus(LocalDate date, PppoeSubscriptionStatus status);
    List<PppoeSubscription> findByExpiryDateAndStatusIn(LocalDate date, Collection<PppoeSubscriptionStatus> statuses);
    // per-company variants for the scheduled jobs (one run per company)
    List<PppoeSubscription> findByExpiryDateLessThanEqualAndStatusAndTenantId(
            LocalDate date, PppoeSubscriptionStatus status, UUID tenantId);
    List<PppoeSubscription> findByExpiryDateAndStatusAndTenantId(
            LocalDate date, PppoeSubscriptionStatus status, UUID tenantId);
    List<PppoeSubscription> findByExpiryDateAndStatusInAndTenantId(
            LocalDate date, Collection<PppoeSubscriptionStatus> statuses, UUID tenantId);
    List<PppoeSubscription> findByCustomerId(UUID customerId);
    List<PppoeSubscription> findByCustomerIdIn(java.util.Collection<UUID> customerIds);
    List<PppoeSubscription> findByCustomerIdxno(Long customerIdxno);
    List<PppoeSubscription> findByAccount_Id(UUID accountId);
    List<PppoeSubscription> findByAccountIdInAndStatusAndExpiryDateGreaterThan(
            Collection<UUID> accountIds, PppoeSubscriptionStatus status, LocalDate expiryAfter);
    Optional<PppoeSubscription> findFirstByCustomerIdAndStatusOrderByCreatedAtDesc(UUID customerId, PppoeSubscriptionStatus status);
}
