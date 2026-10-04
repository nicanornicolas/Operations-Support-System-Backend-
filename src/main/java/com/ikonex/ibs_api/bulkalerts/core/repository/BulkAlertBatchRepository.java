package com.ikonex.ibs_api.bulkalerts.core.repository;

import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface BulkAlertBatchRepository extends JpaRepository<BulkAlertBatch, Long>, JpaSpecificationExecutor<BulkAlertBatch> {

    /**
     * Atomically counts one finished message and closes the batch once every
     * recipient is accounted for. A single UPDATE, so concurrent workers never
     * lose a count.
     */
    @Modifying
    @Query(value = """
            UPDATE bulk_alert_batches SET
                sent_count    = sent_count    + :sent,
                failed_count  = failed_count  + :failed,
                skipped_count = skipped_count + :skipped,
                status = CASE
                    WHEN sent_count + :sent + failed_count + :failed + skipped_count + :skipped >= total_recipients
                        THEN CASE WHEN failed_count + :failed = 0 THEN 'COMPLETED'
                                  WHEN sent_count + :sent = 0 THEN 'FAILED'
                                  ELSE 'PARTIAL' END
                    ELSE 'PROCESSING' END,
                completed_at = CASE
                    WHEN sent_count + :sent + failed_count + :failed + skipped_count + :skipped >= total_recipients
                        THEN :now ELSE completed_at END
            WHERE idxno = :batchId AND status NOT IN ('CANCELLED')
            """, nativeQuery = true)
    int recordOutcome(@Param("batchId") Long batchId,
                      @Param("sent") int sent,
                      @Param("failed") int failed,
                      @Param("skipped") int skipped,
                      @Param("now") LocalDateTime now);
}
