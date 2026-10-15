package com.ikonex.ibs_api.platform.eod;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The end-of-day moves and deletes. Every statement handles at most {@link #BATCH} rows and is
 * repeated until nothing is left, so no statement holds a long lock on a table that RADIUS
 * sign-ins or payments are writing to.
 * <p>
 * Run bound to a company (its rows) or in platform scope with {@code tenantId = null} (rows
 * without a company): row security only lets a job change the rows of the scope it is in.
 * </p>
 * Never touched: a session that is still open (acctstoptime IS NULL), whatever its age, so a
 * 24-hour, weekly or monthly package keeps running through the night.
 */
@Component
@RequiredArgsConstructor
public class EodHousekeeping {

    static final int BATCH = 5_000;
    private static final int MAX_BATCHES = 400;

    private final JdbcTemplate jdbcTemplate;

    /**
     * Moves sessions that ENDED before {@code endedBefore} from radacct to radacct_hist, in one
     * statement per batch: the rows are deleted and inserted together, so a row is never in
     * both tables or in neither.
     */
    public long archiveEndedSessions(UUID tenantId, LocalDateTime endedBefore) {
        return inBatches("""
                WITH moved AS (
                    DELETE FROM radacct
                     WHERE radacctid IN (
                           SELECT radacctid FROM radacct
                            WHERE tenant_id IS NOT DISTINCT FROM CAST(? AS uuid)
                              AND acctstoptime IS NOT NULL
                              AND acctstoptime < ?
                            ORDER BY acctstoptime
                            LIMIT ?)
                    RETURNING *
                )
                INSERT INTO radacct_hist SELECT moved.*, now() FROM moved
                """, tenantId, Timestamp.valueOf(endedBefore), BATCH);
    }

    /** Company audit trail older than the cut-off: deleted for good. */
    public long purgeAuditLog(UUID tenantId, LocalDateTime olderThan) {
        return inBatches("""
                DELETE FROM audit_log
                 WHERE idxno IN (
                       SELECT idxno FROM audit_log
                        WHERE tenant_id IS NOT DISTINCT FROM CAST(? AS uuid)
                          AND access_time < ?
                        LIMIT ?)
                """, tenantId, Timestamp.valueOf(olderThan), BATCH);
    }

    /** Platform audit trail (system administrators) older than the cut-off: deleted for good. */
    public long purgePlatformAuditLog(LocalDateTime olderThan) {
        return inBatches("""
                DELETE FROM platform_audit_log
                 WHERE idxno IN (
                       SELECT idxno FROM platform_audit_log
                        WHERE access_time < ?
                        LIMIT ?)
                """, Timestamp.valueOf(olderThan), BATCH);
    }

    /** RADIUS sign-in results (accepted and rejected attempts) older than the cut-off. */
    public long purgeSignInResults(UUID tenantId, LocalDateTime olderThan) {
        return inBatches("""
                DELETE FROM radpostauth
                 WHERE id IN (
                       SELECT id FROM radpostauth
                        WHERE tenant_id IS NOT DISTINCT FROM CAST(? AS uuid)
                          AND authdate < (CAST(? AS timestamp) AT TIME ZONE 'Africa/Nairobi')
                        LIMIT ?)
                """, tenantId, Timestamp.valueOf(olderThan), BATCH);
    }

    /** Repeats a "change up to LIMIT rows" statement until it changes fewer than LIMIT. */
    private long inBatches(String sql, Object... args) {
        long total = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            int changed = jdbcTemplate.update(sql, args);
            total += changed;
            if (changed < BATCH) {
                break;
            }
        }
        return total;
    }
}
