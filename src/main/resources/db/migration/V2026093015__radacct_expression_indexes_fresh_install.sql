-- ============================================================================
-- Create the radacct expression indexes on a FRESH database only.
--
-- 2026093014 (which did this unconditionally) is WITHDRAWN and its version number is
-- retired -- it must never be reused. It ran CREATE INDEX inside Flyway's transaction,
-- which holds a SHARE lock on radacct for the whole build and blocks FreeRADIUS inserts.
-- radacct is written only by FreeRADIUS (rlm_sql_postgresql) and is the table whose lost
-- accounting writes this work exists to stop, so blocking it during a migration
-- reproduces the original defect. Flyway cannot use CREATE INDEX CONCURRENTLY because it
-- wraps migrations in a transaction.
--
-- Populated databases get these indexes from the out-of-band script instead, run by an
-- operator during an off-peak window:
--     scripts/db/radacct_concurrent_indexes.sql
--
-- This migration exists so a fresh install, CI, or the clean-production stage does not
-- silently end up with no indexes at all -- neither the baseline nor any CI step runs
-- operator scripts. CREATE INDEX on an EMPTY table takes no meaningful lock, so doing it
-- here is safe; on a populated table it is exactly the problem above, hence the guard.
--
-- RadacctIndexStartupValidator checks at boot that all three exist and are indisvalid,
-- failing when Flyway is enabled (production) and warning when it is not (dev/prodcopy).
--
-- Rollback: DROP INDEX IF EXISTS idx_radacct_username_upper;
--           DROP INDEX IF EXISTS idx_radacct_callingstationid_upper;
--           DROP INDEX IF EXISTS idx_radacct_acctupdatetime;
-- ============================================================================

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM radacct) THEN
        RAISE NOTICE
            'radacct is populated: skipping index creation here (CREATE INDEX would block '
            'FreeRADIUS). Run scripts/db/radacct_concurrent_indexes.sql during an off-peak window.';
        RETURN;
    END IF;

    -- idx_radacct_acctupdatetime serves the ingest cursor
    --   WHERE acctupdatetime IS NOT NULL AND (acctupdatetime, radacctid) > (?, ?)
    -- A timestamp alone was never a safe cursor: radacctid is a bigint surrogate and
    -- FreeRADIUS writes several records per session with an identical acctupdatetime.
    EXECUTE 'CREATE INDEX IF NOT EXISTS idx_radacct_acctupdatetime ON radacct (acctupdatetime, radacctid)';

    -- Serves UPPER(r.username) = UPPER(:voucher) in the never_reported probe.
    EXECUTE 'CREATE INDEX IF NOT EXISTS idx_radacct_username_upper ON radacct (UPPER(username))';

    -- Serves UPPER(r.callingstationid) = UPPER(:mac). A plain btree on callingstationid
    -- cannot serve a UPPER() predicate, so without this the live-sessions page seq-scans
    -- radacct once per hotspot row.
    EXECUTE 'CREATE INDEX IF NOT EXISTS idx_radacct_callingstationid_upper '
         || 'ON radacct (UPPER(callingstationid)) WHERE callingstationid IS NOT NULL';

    RAISE NOTICE 'radacct empty: created the three expression indexes inline.';
END $$;