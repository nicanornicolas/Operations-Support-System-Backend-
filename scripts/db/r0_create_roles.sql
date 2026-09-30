-- R0 tenancy roles (blueprint 4.1, 13.11). Cluster-level, so run by ops as a
-- SUPERUSER, once per cluster, before switching the app to ibs_app:
--
--   psql "$SUPERUSER_URL" -v ON_ERROR_STOP=1 \
--        -v app_password="$IBS_APP_PASSWORD" \
--        -v migrator_password="$IBS_MIGRATOR_PASSWORD" \
--        -v radius_password="$IBS_RADIUS_PASSWORD" \
--        -v readonly_password="$IBS_READONLY_PASSWORD" \
--        -v db_name=ibsdb \
--        -f scripts/db/r0_create_roles.sql
--
-- psql only (uses \gexec and -v). From pgAdmin use r0_create_roles_pgadmin.sql.
--
-- Idempotent: existing roles get their attributes and password re-asserted.
-- Passwords come from psql variables only; never commit them.

-- ibs_owner: owns schema objects, never logs in
SELECT 'CREATE ROLE ibs_owner NOLOGIN'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_owner') \gexec

-- ibs_migrator: Flyway + backfill procedures; bypasses RLS, not a superuser
SELECT 'CREATE ROLE ibs_migrator LOGIN'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_migrator') \gexec
SELECT format('ALTER ROLE ibs_migrator LOGIN NOSUPERUSER BYPASSRLS PASSWORD %L', :'migrator_password') \gexec
GRANT ibs_owner TO ibs_migrator;

-- ibs_app: the Spring Boot datasource; RLS always applies
SELECT 'CREATE ROLE ibs_app LOGIN'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') \gexec
SELECT format('ALTER ROLE ibs_app LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB PASSWORD %L', :'app_password') \gexec

-- ibs_radius: FreeRADIUS, least privilege on RADIUS tables only
SELECT 'CREATE ROLE ibs_radius LOGIN'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_radius') \gexec
SELECT format('ALTER ROLE ibs_radius LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD %L', :'radius_password') \gexec

-- ibs_readonly_platform: BI/reporting through platform views
SELECT 'CREATE ROLE ibs_readonly_platform LOGIN'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') \gexec
SELECT format('ALTER ROLE ibs_readonly_platform LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD %L', :'readonly_password') \gexec

SELECT format('GRANT CONNECT ON DATABASE %I TO ibs_app, ibs_migrator, ibs_radius, ibs_readonly_platform', :'db_name') \gexec
SELECT format('GRANT CREATE ON DATABASE %I TO ibs_migrator', :'db_name') \gexec

-- Same grants as V2026092902 (that migration skips roles that did not exist yet).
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

-- Verification (expect: ibs_app super=f bypass=f; ibs_migrator bypass=t)
SELECT rolname, rolsuper, rolbypassrls, rolcanlogin
FROM pg_roles WHERE rolname LIKE 'ibs\_%' ORDER BY 1;
