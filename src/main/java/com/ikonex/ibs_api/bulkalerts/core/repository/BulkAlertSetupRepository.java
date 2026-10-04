package com.ikonex.ibs_api.bulkalerts.core.repository;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BulkAlertSetupRepository extends JpaRepository<BulkAlertSetup, Long> {

    Optional<BulkAlertSetup> findFirstByTenantIdAndChannelAndDefaultSetupTrueAndActiveTrue(
            String tenantId, AlertChannel channel);

    Optional<BulkAlertSetup> findFirstByTenantIdIsNullAndChannelAndDefaultSetupTrueAndActiveTrue(
            AlertChannel channel);

    List<BulkAlertSetup> findByTenantIdOrderByChannelAscIdxnoAsc(String tenantId);

    List<BulkAlertSetup> findByTenantIdIsNullOrderByChannelAscIdxnoAsc();

    List<BulkAlertSetup> findAllByOrderByTenantIdAscChannelAscIdxnoAsc();

    /** Keeps "one default per tenant + channel" true when a new default is chosen. */
    @Modifying
    @Query("""
            update BulkAlertSetup s set s.defaultSetup = false
            where s.channel = :channel and s.idxno <> :keepId
              and ((:tenantId is null and s.tenantId is null) or s.tenantId = :tenantId)
            """)
    int clearOtherDefaults(@Param("tenantId") String tenantId,
                           @Param("channel") AlertChannel channel,
                           @Param("keepId") Long keepId);
}
