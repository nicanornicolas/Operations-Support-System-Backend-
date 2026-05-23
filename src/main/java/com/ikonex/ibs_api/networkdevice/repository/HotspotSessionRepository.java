package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface HotspotSessionRepository extends JpaRepository<HotspotSession, Long> {

    @Query("SELECT s FROM HotspotSession s WHERE s.macAddress = :mac " +
           "AND s.sessionStatus = 'ACTIVE' AND s.expiresAt > :now")
    Optional<HotspotSession> findActiveSessionByMac(String mac, LocalDateTime now);

    @Query("SELECT s FROM HotspotSession s WHERE s.payerPhone = :phone " +
           "AND s.sessionStatus = 'PENDING' ORDER BY s.createdAt DESC")
    List<HotspotSession> findPendingByPayerPhone(String phone);

    Optional<HotspotSession> findByMpesaReference(String mpesaReference);

    List<HotspotSession> findByDeviceIdOrderByCreatedAtDesc(Long deviceId);

    List<HotspotSession> findByMacAddressOrderByCreatedAtDesc(String macAddress);

    List<HotspotSession> findByClientPhoneOrderByCreatedAtDesc(String clientPhone);

    @Query("SELECT s FROM HotspotSession s WHERE s.sessionStatus = 'ACTIVE' " +
           "AND s.expiresAt <= :threshold")
    List<HotspotSession> findSessionsExpiringSoon(LocalDateTime threshold);
}