package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.DeviceMacHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
public interface DeviceMacHistoryRepository extends JpaRepository<DeviceMacHistory, Long> {

    // Get all saved devices for a phone number (for quick-select on packages page)
    List<DeviceMacHistory> findByPhoneNumberOrderByLastUsedAtDesc(String phoneNumber);

    // Check if this phone+MAC combo already exists
    Optional<DeviceMacHistory> findByPhoneNumberAndMacAddress(String phoneNumber, String macAddress);

    // Find all phones that have used a specific MAC (for reconnection lookup)
    List<DeviceMacHistory> findByMacAddress(String macAddress);
}