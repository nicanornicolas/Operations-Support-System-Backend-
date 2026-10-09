package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.DeviceMacHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
public interface DeviceMacHistoryRepository extends JpaRepository<DeviceMacHistory, Long> {

    List<DeviceMacHistory> findByPhoneNumberOrderByLastUsedAtDesc(String phoneNumber);

    /** One company's row for a device. There is one row per company, phone and MAC. */
    Optional<DeviceMacHistory> findByPhoneNumberAndMacAddressAndTenantId(String phoneNumber, String macAddress, java.util.UUID tenantId);

    /** Work with no company bound (a router still on the old login page): the row used last. */
    Optional<DeviceMacHistory> findFirstByPhoneNumberAndMacAddressOrderByLastUsedAtDesc(String phoneNumber, String macAddress);

    List<DeviceMacHistory> findByMacAddress(String macAddress);
}