-- ============================================================================
-- radacct: replace the fail-closed acctinterval CHECK with a sanitizing trigger.
--
-- Why the CHECK must go: radacct has no application-side writer. FreeRADIUS
-- (rlm_sql_postgresql, see radius/mods-enabled/sql) is the only writer, and the NAS still
-- emits negative acctinterval / acctsessiontime values. A CHECK turns a recoverable value
-- into a rejected accounting write, and for a zero-traffic idle session the Start and Stop
-- records are the only records there are -- so a rejected write is permanently lost byte
-- counters. The trigger nulls the offending value instead: the row always lands, the
-- liveness guard already defaults to 300s, and nothing downstream reads a negative
-- duration.
--
-- TIMEZONE IS NOT SET HERE, deliberately. An earlier version of this file ended with
-- `ALTER DATABASE ... SET timezone` / `ALTER ROLE ... SET timezone`. That statement set
-- was removed because it cannot run under the Flyway role: per r0_create_roles.sql the
-- migrator is NOSUPERUSER, NOCREATEROLE, and is granted CREATE ON DATABASE but is NOT
-- the database owner. ALTER DATABASE ... SET requires ownership, so it raises
-- `must be owner of database`; the raise escapes the DO block and, because Flyway runs
-- PostgreSQL migrations in a transaction, the failure rolls back THIS ENTIRE MIGRATION
-- -- including the trigger below. Server configuration does not belong in a schema
-- migration anyway.
--
-- Apply the timezone with scripts/db/set_timezone.sql, run by a privileged operator
-- (postgres / pgAdmin), after the app and FreeRADIUS are restarted -- the setting only
-- affects new sessions.
--
-- Rollback: DROP TRIGGER trg_radacct_sanitize_accounting ON radacct;
--           DROP FUNCTION radacct_sanitize_accounting();
--           (the CHECK is deliberately not restored)
-- ============================================================================

-- 1. Drop the fail-closed CHECK in favour of the sanitizing trigger.
ALTER TABLE radacct DROP CONSTRAINT IF EXISTS chk_radacct_acctinterval_positive;

-- 2. Repair existing rows. ONLY impossible values are nulled -- negative durations --
--    so no recorded measurement is destroyed. acctinterval = 0 is deliberately left
--    alone: a zero-length interval is a legitimate reading, and every consumer already
--    guards it (`CASE WHEN COALESCE(ra.acctinterval, 0) <= 0 THEN NULL ELSE
--    ra.acctinterval END`). Nulling 0 would add nothing and would erase the difference
--    between "zero seconds" and "no data", which the read layer is where that belongs.
UPDATE radacct SET acctinterval = NULL
 WHERE acctinterval IS NOT NULL AND acctinterval < 0;

UPDATE radacct SET acctsessiontime = NULL
 WHERE acctsessiontime IS NOT NULL AND acctsessiontime < 0;

-- 3. Sanitizing trigger. RAISE WARNING only -- a trigger on this table must
--    never abort FreeRADIUS's write.
CREATE OR REPLACE FUNCTION radacct_sanitize_accounting() RETURNS trigger AS $$
BEGIN
    -- Negative only. Zero is a real reading and is preserved; consumers already map
    -- 0 and NULL to the same 300s default.
    IF NEW.acctinterval IS NOT NULL AND NEW.acctinterval < 0 THEN
        RAISE WARNING 'radacct: nulling negative acctinterval=% for username=%',
            NEW.acctinterval, NEW.username;
        NEW.acctinterval := NULL;
    END IF;
    IF NEW.acctsessiontime IS NOT NULL AND NEW.acctsessiontime < 0 THEN
        RAISE WARNING 'radacct: nulling negative acctsessiontime=% for username=%',
            NEW.acctsessiontime, NEW.username;
        NEW.acctsessiontime := NULL;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_radacct_sanitize_accounting ON radacct;

CREATE TRIGGER trg_radacct_sanitize_accounting
  BEFORE INSERT OR UPDATE ON radacct
  FOR EACH ROW EXECUTE FUNCTION radacct_sanitize_accounting();
