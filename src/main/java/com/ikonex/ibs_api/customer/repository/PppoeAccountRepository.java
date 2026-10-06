package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PppoeAccountRepository extends JpaRepository<PppoeAccount, UUID> {
    Optional<PppoeAccount> findByUsername(String username);
    List<PppoeAccount> findByUsernameIn(java.util.Collection<String> usernames);
    List<PppoeAccount> findByCustomerId(UUID customerId);
    List<PppoeAccount> findByCustomerIdxno(Long customerIdxno);
    boolean existsByCustomerId(UUID customerId);
    long countByNetworkDeviceId(Long networkDeviceId);

    List<PppoeAccount> findByStationIdAndCompanyId(Long stationId, String companyId);
    List<PppoeAccount> findByNetworkDeviceIdAndCompanyId(Long networkDeviceId, String companyId);
    List<PppoeAccount> findByStatusAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(PppoeAccountStatus status);
    List<PppoeAccount> findByStatusAndCompanyIdIgnoreCaseAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(
            PppoeAccountStatus status, String companyId);
}
