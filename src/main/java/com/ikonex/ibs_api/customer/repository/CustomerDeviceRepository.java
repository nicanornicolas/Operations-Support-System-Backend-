package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.CustomerDevice;
import com.ikonex.ibs_api.customer.enums.CustomerDeviceStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerDeviceRepository extends JpaRepository<CustomerDevice, Long> {
    List<CustomerDevice> findByCustomerIdxno(Long customerIdxno);
    Optional<CustomerDevice> findByMacAddressAndTenantId(String macAddress, java.util.UUID tenantId);

    Optional<CustomerDevice> findFirstByMacAddressOrderByIdxnoDesc(String macAddress);

    /**
     * The device with this address in the company the work is bound to. The same device may
     * be registered with several companies (V2026101381), so "the device with this address"
     * only has one answer inside a company. Work bound to no company (platform scope) gets
     * the most recently registered one.
     */
    default Optional<CustomerDevice> findInBoundCompany(String macAddress) {
        java.util.UUID tenant = com.ikonex.ibs_api.platform.tenancy.TenantContext.current()
                .map(com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding::tenantId)
                .orElse(null);
        return tenant != null
                ? findByMacAddressAndTenantId(macAddress, tenant)
                : findFirstByMacAddressOrderByIdxnoDesc(macAddress);
    }
    List<CustomerDevice> findByStatus(CustomerDeviceStatus status);
}
