-- ============================================================================
-- Set the database timezone to Africa/Nairobi. OPERATOR SCRIPT, NOT A FLYWAY MIGRATION.
--
-- Run as a privileged role (postgres or pgAdmin superuser) against PRODUCTION:
--     psql -U postgres -d ibsdb -f scripts/db/set_timezone.sql
--
-- Why this is not a migration: the Flyway role (ibs_migrator) is NOSUPERUSER and NOCREATEROLE
-- and holds only CREATE ON DATABASE -- it is not the database owner. ALTER DATABASE ... SET
-- requires ownership, so a migration containing it raises `must be owner of database` and, in
-- a Flyway transaction, that rolls back the whole migration. Verified against
-- scripts/db/r0_create_roles.sql.
--
-- Why it matters: the Postgres image writes an explicit `timezone` into postgresql.conf at
-- init and ./postgres/data is a persistent bind mount, so the TZ=Africa/Nairobi in
-- docker-compose.yml does not control the session timezone. Without this,
--   - the Payments Ledger's KPI thresholds (DATE_TRUNC('day'|'week'|'month', LOCALTIMESTAMP)
--     in PaymentsReceivedService) bucket the wrong days,
--   - a POSTGRES reports CONNECTING/NOT_CONNECTED against a shifted clock,
--   - FreeRADIUS writes timestamps three hours out of step with the application.
--
-- AFTER RUNNING: restart the application and FreeRADIUS. These settings apply only to NEW
-- connections, so existing pooled sessions keep the old value.
--
-- Rollback: run the RESET statements in the verification block at the bottom.
-- ============================================================================

ALTER DATABASE :"db_name" SET timezone TO 'Africa/Nairobi';

DO $$
DECLARE
    role_name text := :"role_name";
BEGIN
    IF role_name IS NOT NULL AND role_name <> '' THEN
        EXECUTE format('ALTER ROLE %I SET timezone TO %L', role_name, 'Africa/Nairobi');
    END IF;
END;
$$;

\echo '--- verification (run in a NEW session) ---'
SHOW timezone;

SELECT d.datname AS database,
       s.setconfig AS db_timezone
  FROM pg_database d
  LEFT JOIN pg_db_role_setting s ON s.setdatabase = d.oid
 WHERE d.datname = current_database();

-- ---------------------------------------------------------------------------
-- Rollback, if ever needed:
--
--   ALTER DATABASE :"db_name" RESET timezone;
--   ALTER ROLE :"role_name" RESET timezone;
--
-- Then restart the application and FreeRADIUS.
-- ---------------------------------------------------------------------------