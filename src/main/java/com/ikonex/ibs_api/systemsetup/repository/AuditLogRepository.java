package com.ikonex.ibs_api.systemsetup.repository;

import com.ikonex.ibs_api.systemsetup.entity.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    java.util.List<AuditLog> findByStationIdAndCompanyId(String stationId, String companyId);

    java.util.List<AuditLog> findByCompanyId(String companyId);
}