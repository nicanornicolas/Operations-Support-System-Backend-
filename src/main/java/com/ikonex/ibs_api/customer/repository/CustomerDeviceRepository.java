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
    Optional<CustomerDevice> findByMacAddress(String macAddress);
    List<CustomerDevice> findByStatus(CustomerDeviceStatus status);
    boolean existsByMacAddress(String macAddress);
}
