package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.DeviceMacHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
public interface DeviceMacHistoryRepository extends JpaRepository<DeviceMacHistory, Long> {

    List<DeviceMacHistory> findByPhoneNumberOrderByLastUsedAtDesc(String phoneNumber);

    Optional<DeviceMacHistory> findByPhoneNumberAndMacAddress(String phoneNumber, String macAddress);

    List<DeviceMacHistory> findByMacAddress(String macAddress);
}