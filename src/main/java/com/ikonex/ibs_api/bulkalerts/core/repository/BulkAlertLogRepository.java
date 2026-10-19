package com.ikonex.ibs_api.bulkalerts.core.repository;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface BulkAlertLogRepository extends JpaRepository<BulkAlertLog, Long>, JpaSpecificationExecutor<BulkAlertLog> {

    boolean existsByIdempotencyKeyAndChannel(String idempotencyKey, AlertChannel channel);

    Page<BulkAlertLog> findByRecipientUserRefAndChannelOrderByCreatedAtDesc(
            String userRef, AlertChannel channel, Pageable pageable);

    Optional<BulkAlertLog> findByIdxnoAndRecipientUserRefAndChannel(Long idxno, String userRef, AlertChannel channel);

    long countByRecipientUserRefAndChannelAndReadAtIsNullAndStatus(
            String userRef, AlertChannel channel, com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus status);

    /** Messages actually sent today through a setup, for its daily_limit. */
    @Query("""
            select count(l) from BulkAlertLog l
            where l.setupId = :setupId and l.sentAt >= :since
              and l.status = com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus.SENT
            """)
    long countSentSince(@Param("setupId") Long setupId, @Param("since") LocalDateTime since);

    @Modifying
    @Query("""
            update BulkAlertLog l set l.readAt = :now
            where l.recipientUserRef = :userRef and l.channel = :channel and l.readAt is null
            """)
    int markAllRead(@Param("userRef") String userRef,
                    @Param("channel") AlertChannel channel,
                    @Param("now") LocalDateTime now);
}
