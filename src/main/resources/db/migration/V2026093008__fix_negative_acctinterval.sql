-- ============================================================================
-- Fix negative radacct.acctinterval values and prevent recurrence
--
-- Background: radacct.acctinterval was storing negative integers (-10500 etc.)
-- due to a timezone/encoding mismatch in the write path. The Java liveness
-- guard COALESCE(NULLIF(acctinterval, 0), 300) only handled 0/NULL, not
-- negatives. A negative value fed into MAKE_INTERVAL(secs => 3 * acctinterval)
-- produced a future-pointing window, making every affected session appear
-- "lost contact" regardless of how recently it reported.
--
-- This migration:
--   1. Repairs existing bad rows across the ENTIRE table (open and closed
--      sessions alike) — the CHECK constraint added in step 2 validates
--      against every existing row, so every bad value must be cleaned first.
--   2. Adds a CHECK constraint so future bad writes fail loudly instead of
--      silently corrupting the liveness check.
-- ============================================================================

-- 1. Repair existing bad data — the constraint below applies table-wide, so
--    every existing row must satisfy it. NULLing the column is safe because
--    the app guard already defaults to 300s when acctinterval is NULL or <= 0.
UPDATE radacct
SET    acctinterval = NULL
WHERE  acctinterval IS NOT NULL
  AND  acctinterval <= 0;

-- 2. Prevent future bad writes. If the upstream write-side bug is still active,
--    this will cause FreeRADIUS interim-update writes to fail loudly rather
--    than silently corrupting liveness data. That is the desired behaviour:
--    fail-closed, not silently wrong.
ALTER TABLE radacct
  ADD CONSTRAINT chk_radacct_acctinterval_positive
  CHECK (acctinterval IS NULL OR acctinterval > 0);

-- 3. Helpful index for the monitoring query and any future acctinterval audits.
--    radacct_updatetime_idx already exists on acctupdatetime; this covers the
--    WHERE acctstoptime IS NULL filter used everywhere in live-session logic.
CREATE INDEX IF NOT EXISTS idx_radacct_acctinterval_open
  ON radacct (acctinterval)
  WHERE acctstoptime IS NULL;
