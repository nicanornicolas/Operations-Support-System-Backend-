-- ============================================================================
-- radacct: replace the hard acctinterval CHECK with a sanitizing trigger,
-- and make the Africa/Nairobi database timezone reproducible.
--
-- Why the CHECK must go: radacct has no application-side writer. FreeRADIUS
-- (rlm_sql_postgresql, see radius/mods-enabled/sql) is the only writer, and §18.1
-- confirms the NAS still emits negative acctinterval / acctsessiontime values.
-- A CHECK turns a recoverable value into a rejected accounting write, and for a
-- zero-traffic idle session the Start and Stop records are the only records
-- there are -- so a rejected write is permanently lost byte counters. The
-- trigger nulls the offending value instead: the row always lands, the liveness
-- guard already defaults to 300s, and nothing downstream reads a negative
-- duration.
--
-- Timezone: docker-compose sets TZ=Africa/Nairobi on every service, but the
-- Postgres image writes an explicit `timezone` into postgresql.conf at init and
-- ./postgres/data is a persistent bind mount, so TZ does not control the session
-- timezone. §17's fix was an out-of-repo manual edit; this makes it reproducible.
-- ALTER DATABASE covers FreeRADIUS's connections too.
--
-- Rollback: DROP TRIGGER trg_radacct_sanitize_accounting ON radacct;
--           DROP FUNCTION radacct_sanitize_accounting();
--           (the CHECK is deliberately not restored)
--           ALTER DATABASE <db> RESET timezone;
-- ============================================================================

-- 1. Drop the fail-closed CHECK in favour of the sanitizing trigger.
ALTER TABLE radacct DROP CONSTRAINT IF EXISTS chk_radacct_acctinterval_positive;

-- 2. Repair existing rows. Only already-unusable values are nulled, so no
--    information is lost: every consumer either filters IS NOT NULL or treats
--    <= 0 as "use the 300s default".
UPDATE radacct SET acctinterval = NULL
 WHERE acctinterval IS NOT NULL AND acctinterval <= 0;

UPDATE radacct SET acctsessiontime = NULL
 WHERE acctsessiontime IS NOT NULL AND acctsessiontime < 0;

-- 3. Sanitizing trigger. RAISE WARNING only -- a trigger on this table must
--    never abort FreeRADIUS's write.
CREATE OR REPLACE FUNCTION radacct_sanitize_accounting() RETURNS trigger AS $$
BEGIN
    IF NEW.acctinterval IS NOT NULL AND NEW.acctinterval <= 0 THEN
        RAISE WARNING 'radacct: nulling non-positive acctinterval=% for username=%',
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

-- 4. Durable timezone. Wrapped in a DO block: ALTER ROLE SET requires privileges
--    the app's Flyway role may not hold, and a missing timezone setting must not
--    abort the whole migration (and with it the trigger above).
DO $$
DECLARE
    db_name text := current_database();
    role_name text := current_user;
BEGIN
    EXECUTE format('ALTER DATABASE %I SET timezone TO %L', db_name, 'Africa/Nairobi');
    BEGIN
        EXECUTE format('ALTER ROLE %I SET timezone TO %L', role_name, 'Africa/Nairobi');
    EXCEPTION WHEN insufficient_privilege THEN
        RAISE WARNING 'No privilege to set timezone on role %; database-level setting still applies', role_name;
    END;
END;
$$;
