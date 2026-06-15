package com.ikonex.ibs_api.customer.hotspot.repository;

import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface HotspotVoucherSessionRepository extends JpaRepository<HotspotVoucherSession, UUID> {
    List<HotspotVoucherSession> findByStatus(String status);
    List<HotspotVoucherSession> findByStatusAndExpiresAtBefore(String status, LocalDateTime now);
    long countByVoucherCodeAndStatus(String voucherCode, String status);
    List<HotspotVoucherSession> findByVoucherCodeAndStatus(String voucherCode, String status);
}
