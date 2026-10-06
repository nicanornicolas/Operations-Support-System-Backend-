package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession;
import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSessionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProvisioningSessionRepository extends JpaRepository<ProvisioningSession, UUID> {
    Optional<ProvisioningSession> findBySessionTokenId(String sessionTokenId);
    List<ProvisioningSession> findByDeviceIdAndStatusIn(Long deviceId, List<ProvisioningSessionStatus> statuses);
    boolean existsByWireguardPublicKey(String wireguardPublicKey);
    Optional<ProvisioningSession> findFirstByDeviceIdOrderByCreatedAtDesc(Long deviceId);
    @Modifying
    void deleteByDeviceId(Long deviceId);
}
