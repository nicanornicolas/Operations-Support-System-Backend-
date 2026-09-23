package com.ikonex.ibs_api.domain.session.repository;

import com.ikonex.ibs_api.domain.session.entity.NetworkOutage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.UUID;

@Repository
public interface NetworkOutageRepository extends JpaRepository<NetworkOutage, UUID> {
    List<NetworkOutage> findByCompanyIdAndStatus(String companyId, com.ikonex.ibs_api.domain.session.entity.OutageStatus status);
    List<NetworkOutage> findByStationIdAndStatus(String stationId, com.ikonex.ibs_api.domain.session.entity.OutageStatus status);
}
