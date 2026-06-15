package com.ikonex.ibs_api.customer.hotspot.repository;

import com.ikonex.ibs_api.customer.hotspot.model.HotspotVoucherPackage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.UUID;
import java.util.List;

@Repository
public interface HotspotVoucherPackageRepository extends JpaRepository<HotspotVoucherPackage, UUID> {
    List<HotspotVoucherPackage> findByIsActiveTrue();
}
