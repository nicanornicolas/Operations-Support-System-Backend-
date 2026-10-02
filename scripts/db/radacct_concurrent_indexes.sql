-- ============================================================================
-- Build the radacct expression indexes CONCURRENTLY, outside Flyway.
--
-- Run as the table owner (or superuser) during an off-peak window:
--     psql -U postgres -d ibsdb -f scripts/db/radacct_concurrent_indexes.sql
--
-- Why not a migration: Flyway wraps each migration in a transaction and
-- CREATE INDEX CONCURRENTLY cannot run inside one. A plain CREATE INDEX -- which is what
-- the withdrawn V2026093014 did -- holds a SHARE lock on radacct for the whole build and
-- blocks FreeRADIUS inserts. radacct is written only by FreeRADIUS (rlm_sql_postgresql)
-- and is the table whose lost accounting writes this work is about, so blocking it during
-- a migration reproduces the original defect.
--
-- 2026093014 is WITHDRAWN; its version number is retired and must never be reused. No
-- flyway_schema_history row is written for it. This script is idempotent.
--
-- AFTER RUNNING: restart the application. RadacctIndexStartupValidator checks at boot that
-- both required expression indexes are present and indisvalid (fails in production, warns
-- in dev), so a half-built index is caught rather than silently slowing the ledger.
--
-- CONCURRENTLY cannot run inside a transaction: do NOT wrap this in BEGIN/COMMIT.
--
-- Rollback: DROP INDEX CONCURRENTLY IF EXISTS idx_radacct_username_upper;
--           DROP INDEX CONCURRENTLY IF EXISTS idx_radacct_callingstationid_upper;
--           DROP INDEX CONCURRENTLY IF EXISTS idx_radacct_acctupdatetime;
-- ============================================================================

\timing on

-- Before creating anything, see what already exists. On the current production schema:
--   radacct_updatetime_idx  (acctupdatetime)                -- already present
--   radacct_username / idx_radacct_username  (username)     -- present, but cannot serve UPPER()
--   idx_radacct_active_cpe  (callingstationid, partial)     -- present, but cannot serve UPPER()
-- A plain btree on a column cannot serve a UPPER() predicate, which is why the two
-- expression indexes below are genuinely required rather than duplicate.
\echo '--- existing radacct indexes ---'
SELECT indexname, indexdef FROM pg_indexes WHERE tablename = 'radacct' ORDER BY indexname;

-- REQUIRED. Serves UPPER(r.username) = UPPER(:voucher) / UPPER(:mac) in the
-- never_reported probe. This is a seq scan per hotspot row without it.
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_radacct_username_upper
    ON radacct (UPPER(username));

-- REQUIRED. Serves UPPER(r.callingstationid) = UPPER(:mac). Same per-row scan problem.
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_radacct_callingstationid_upper
    ON radacct (UPPER(callingstationid))
    WHERE callingstationid IS NOT NULL;

-- OPTIMISATION, NOT A FIX. radacct_updatetime_idx on acctupdatetime alone already exists
-- and a btree on the leading column of a row comparison can serve
-- (acctupdatetime, radacctid) > (?, ?), so the ingest cursor is not sequential-scanning.
-- The composite only removes the per-row radacctid filter inside a timestamp group -- which
-- does happen, because FreeRADIUS writes several accounting records per session with an
-- identical acctupdatetime. Safe to skip if you would rather not take the build time.
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_radacct_acctupdatetime
    ON radacct (acctupdatetime, radacctid);

-- A failed CONCURRENTLY build leaves an INVALID index: it exists, so the planner may choose
-- it, but it cannot serve reads. Drop and re-run if any row appears here.
\echo '--- INVALID indexes (must be empty; drop and re-run if not) ---'
SELECT c.relname AS invalid_index
  FROM pg_index i
  JOIN pg_class c ON c.oid = i.indexrelid
 WHERE i.indisvalid = false;

\echo '--- confirm the ingest cursor is index-served (enable_seqscan off is demo-only) ---'
SET enable_seqscan = off;
EXPLAIN (COSTS OFF)
SELECT * FROM radacct
 WHERE acctupdatetime IS NOT NULL
   AND (acctupdatetime, radacctid) > (TIMESTAMP '2026-01-01', 0::bigint)
 ORDER BY acctupdatetime ASC, radacctid ASC
 LIMIT 500;
RESET enable_seqscan;

\echo '--- final index list ---'
SELECT indexname FROM pg_indexes WHERE tablename = 'radacct' ORDER BY indexname;