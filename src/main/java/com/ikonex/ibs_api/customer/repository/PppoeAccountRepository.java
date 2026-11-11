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

    Optional<PppoeAccount> findByAccountNumberIgnoreCase(String accountNumber);

    boolean existsByAccountNumberIgnoreCase(String accountNumber);
    List<PppoeAccount> findByUsernameIn(java.util.Collection<String> usernames);

    /** Lower-cased usernames of PPPoE accounts (any company) matching the given lower-cased values. */
    @org.springframework.data.jpa.repository.Query(value = "SELECT LOWER(username) FROM pppoe_accounts WHERE LOWER(username) IN (:usernames)", nativeQuery = true)
    List<String> findUsernamesLowerIn(@org.springframework.data.repository.query.Param("usernames") java.util.Collection<String> usernames);
    List<PppoeAccount> findByCustomerId(UUID customerId);
    List<PppoeAccount> findByCustomerIdxno(Long customerIdxno);
    List<PppoeAccount> findByCustomerIdxnoIn(java.util.Collection<Long> customerIdxnos);
    boolean existsByCustomerId(UUID customerId);
    long countByNetworkDeviceId(Long networkDeviceId);

    /** Accounts on a router that still sign in (isActive): they block removing the router. */
    long countByNetworkDeviceIdAndIsActiveTrue(Long networkDeviceId);

    List<PppoeAccount> findByStationIdAndCompanyId(Long stationId, String companyId);
    List<PppoeAccount> findByNetworkDeviceIdAndCompanyId(Long networkDeviceId, String companyId);
    List<PppoeAccount> findByStatusAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(PppoeAccountStatus status);
    List<PppoeAccount> findByStatusAndCompanyIdIgnoreCaseAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(
            PppoeAccountStatus status, String companyId);
}
