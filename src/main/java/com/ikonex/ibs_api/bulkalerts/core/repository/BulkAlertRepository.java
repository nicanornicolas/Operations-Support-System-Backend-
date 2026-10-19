package com.ikonex.ibs_api.bulkalerts.core.repository;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertStatus;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface BulkAlertRepository extends JpaRepository<BulkAlert, Long>, JpaSpecificationExecutor<BulkAlert> {

    /** The single ACTIVE alert for a tenant (null = platform) + trigger (+ days_before). */
    @Query("""
            select a from BulkAlert a
            where a.status = :status and a.alertTypeCode = :typeCode
              and ((:tenantId is null and a.tenantId is null) or a.tenantId = :tenantId)
              and ((:daysBefore is null and a.daysBefore is null) or a.daysBefore = :daysBefore)
            """)
    List<BulkAlert> findByScope(@Param("status") AlertStatus status,
                                @Param("typeCode") String typeCode,
                                @Param("tenantId") String tenantId,
                                @Param("daysBefore") Integer daysBefore);

    default Optional<BulkAlert> findActive(String tenantId, String typeCode, Integer daysBefore) {
        return findByScope(AlertStatus.ACTIVE, typeCode, tenantId, daysBefore).stream().findFirst();
    }

    /** Distinct reminder offsets configured by any tenant or the platform, e.g. [3, 1]. */
    @Query("""
            select distinct a.daysBefore from BulkAlert a
            where a.status = com.ikonex.ibs_api.bulkalerts.core.domain.AlertStatus.ACTIVE
              and a.alertTypeCode = :typeCode and a.daysBefore is not null
            """)
    List<Integer> findActiveDaysBefore(@Param("typeCode") String typeCode);

    /** Scheduled manual campaigns whose next run is due. */
    @Query("""
            select a from BulkAlert a
            where a.status = com.ikonex.ibs_api.bulkalerts.core.domain.AlertStatus.ACTIVE
              and a.alertTypeCode = 'MANUAL' and a.nextRunAt is not null and a.nextRunAt <= :now
            order by a.nextRunAt
            """)
    List<BulkAlert> findDueCampaigns(@Param("now") LocalDateTime now);
}
