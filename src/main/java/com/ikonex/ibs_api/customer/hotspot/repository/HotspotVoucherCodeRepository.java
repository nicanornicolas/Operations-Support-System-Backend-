package com.ikonex.ibs_api.customer.hotspot.repository;

import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface HotspotVoucherCodeRepository extends JpaRepository<HotspotVoucherCode, UUID> {
    Optional<HotspotVoucherCode> findByCode(String code);
}
