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

    // Find active session by MAC — used on reconnection check
    @Query("SELECT s FROM HotspotSession s WHERE s.macAddress = :mac " +
           "AND s.sessionStatus = 'ACTIVE' AND s.expiresAt > :now")
    Optional<HotspotSession> findActiveSessionByMac(String mac, LocalDateTime now);

    // Find pending session by payer phone — used when Safaricom callback arrives
    @Query("SELECT s FROM HotspotSession s WHERE s.payerPhone = :phone " +
           "AND s.sessionStatus = 'PENDING' ORDER BY s.createdAt DESC")
    List<HotspotSession> findPendingByPayerPhone(String phone);

    // Find by M-Pesa reference
    Optional<HotspotSession> findByMpesaReference(String mpesaReference);

    // All sessions for a device (admin view)
    List<HotspotSession> findByDeviceIdOrderByCreatedAtDesc(Long deviceId);

    // All sessions for a MAC address (history)
    List<HotspotSession> findByMacAddressOrderByCreatedAtDesc(String macAddress);

    // All sessions for a client phone
    List<HotspotSession> findByClientPhoneOrderByCreatedAtDesc(String clientPhone);

    // Sessions expiring soon — used by scheduler
    @Query("SELECT s FROM HotspotSession s WHERE s.sessionStatus = 'ACTIVE' " +
           "AND s.expiresAt <= :threshold")
    List<HotspotSession> findSessionsExpiringSoon(LocalDateTime threshold);
}