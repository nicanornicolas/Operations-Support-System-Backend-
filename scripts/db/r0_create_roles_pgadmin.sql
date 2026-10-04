-- R0 tenancy roles — pgAdmin / any SQL client version of r0_create_roles.sql
-- (pgAdmin cannot run psql meta-commands such as \gexec or -v variables).
--
-- HOW TO RUN
--   1. Connect to ibsdb as a SUPERUSER (in the docker setup, POSTGRES_USER is one).
--   2. Replace the four REPLACE_ME values below in the query editor ONLY.
--      Do not save this file with real passwords, and clear the query history afterwards.
--   3. Execute the whole script (F5). It is idempotent: re-running re-asserts
--      attributes and passwords.
--   4. The last SELECT shows the result; expect ibs_app super=false bypass=false,
--      ibs_migrator bypass=true.
--
-- If the server has log_statement = 'all' or 'ddl', the passwords appear in the
-- server log; switch it off for this session first:  SET log_statement = 'none';

SET log_statement = 'none';

DO $$
DECLARE
  app_pw       text := 'REPLACE_ME_APP';
  migrator_pw  text := 'REPLACE_ME_MIGRATOR';
  radius_pw    text := 'REPLACE_ME_RADIUS';
  readonly_pw  text := 'REPLACE_ME_READONLY';
BEGIN
  IF NOT (SELECT rolsuper FROM pg_roles WHERE rolname = current_user) THEN
    RAISE EXCEPTION 'Run this script as a superuser (current_user=%)', current_user;
  END IF;
  IF app_pw LIKE 'REPLACE_ME%' OR migrator_pw LIKE 'REPLACE_ME%'
     OR radius_pw LIKE 'REPLACE_ME%' OR readonly_pw LIKE 'REPLACE_ME%' THEN
    RAISE EXCEPTION 'Set all four passwords before running';
  END IF;

  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_owner') THEN
    CREATE ROLE ibs_owner NOLOGIN;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_migrator') THEN
    CREATE ROLE ibs_migrator LOGIN;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
    CREATE ROLE ibs_app LOGIN;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_radius') THEN
    CREATE ROLE ibs_radius LOGIN;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
    CREATE ROLE ibs_readonly_platform LOGIN;
  END IF;

  EXECUTE format('ALTER ROLE ibs_migrator LOGIN NOSUPERUSER BYPASSRLS PASSWORD %L', migrator_pw);
  EXECUTE format('ALTER ROLE ibs_app LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB PASSWORD %L', app_pw);
  EXECUTE format('ALTER ROLE ibs_radius LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD %L', radius_pw);
  EXECUTE format('ALTER ROLE ibs_readonly_platform LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD %L', readonly_pw);

  GRANT ibs_owner TO ibs_migrator;
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO ibs_app, ibs_migrator, ibs_radius, ibs_readonly_platform',
                 current_database());
  EXECUTE format('GRANT CREATE ON DATABASE %I TO ibs_migrator', current_database());
END $$;

-- Grants (same as V2026092902 and r0_create_roles.sql)
CREATE SCHEMA IF NOT EXISTS app;
GRANT USAGE, CREATE ON SCHEMA public, app TO ibs_migrator;
GRANT USAGE ON SCHEMA public, app TO ibs_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ibs_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ibs_app;
ALTER DEFAULT PRIVILEGES FOR ROLE ibs_migrator IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ibs_app;
ALTER DEFAULT PRIVILEGES FOR ROLE ibs_migrator IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO ibs_app;
ALTER DEFAULT PRIVILEGES FOR ROLE ibs_owner    IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ibs_app;
ALTER DEFAULT PRIVILEGES FOR ROLE ibs_owner    IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO ibs_app;
GRANT USAGE ON SCHEMA public, app TO ibs_radius, ibs_readonly_platform;
GRANT SELECT ON radcheck, radreply, radusergroup, radgroupcheck, radgroupreply, nas TO ibs_radius;
GRANT SELECT, INSERT, UPDATE ON radacct, radpostauth TO ibs_radius;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ibs_radius;

RESET log_statement;

SELECT rolname, rolsuper, rolbypassrls, rolcanlogin
FROM pg_roles WHERE rolname LIKE 'ibs\_%' ORDER BY 1;
