package com.ikonex.ibs_api.domain.entitlement.repository;

import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ServiceEntitlementRepository extends JpaRepository<ServiceEntitlement, UUID>, JpaSpecificationExecutor<ServiceEntitlement> {

    Optional<ServiceEntitlement> findByEntitlementCode(String entitlementCode);
    Optional<ServiceEntitlement> findByServiceOrderId(UUID serviceOrderId);
    List<ServiceEntitlement> findByCustomerIdAndStatus(Long customerId, EntitlementStatus status);
    Optional<ServiceEntitlement> findByRouterIdAndMacAddressAndStatus(Long routerId, String macAddress, EntitlementStatus status);
    Optional<ServiceEntitlement> findByMacAddressAndServiceTypeAndStatus(String macAddress, ServiceType serviceType, EntitlementStatus status);

    /** Tenant-scoped variant; a MAC may carry entitlements in several companies. */
    List<ServiceEntitlement> findByMacAddressAndServiceTypeAndStatusAndCompanyIdOrderByCreatedAtAsc(
            String macAddress, ServiceType serviceType, EntitlementStatus status, UUID companyId);
    long countByMacAddressAndStatus(String macAddress, EntitlementStatus status);

    /** Other entitlements of this MAC that still grant access: ACTIVE and not yet past their expiry. */
    long countByMacAddressAndStatusAndIdNotAndExpiresAtAfter(String macAddress, EntitlementStatus status, UUID id,
                                                            LocalDateTime now);
    List<ServiceEntitlement> findByStatusAndExpiresAtBefore(EntitlementStatus status, LocalDateTime cutoffTime);

    List<ServiceEntitlement> findByStatusAndExpiresAtBeforeAndCompanyId(
            EntitlementStatus status, LocalDateTime cutoffTime, UUID companyId);
}
