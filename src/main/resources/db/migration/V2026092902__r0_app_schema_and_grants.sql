-- R0 (blueprint 4.1, 13.11): app schema + privileges for the tenancy roles.
--
-- Roles are cluster-level and BYPASSRLS can only be granted by a superuser, so
-- the roles themselves are created by the ops script scripts/db/r0_create_roles.sql,
-- not here. This migration is self-guarding: each grant block runs only when its
-- role already exists, and it is safe on a database where none of them exist yet.
-- The ops script re-applies the same grants after creating the roles.
--
-- Legacy tables with no entity in this repo are deliberately included in the
-- grants (owner decision 2026-09-26: keep them until their usage is confirmed).

CREATE SCHEMA IF NOT EXISTS app;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
    GRANT USAGE ON SCHEMA public, app TO ibs_app;
    GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ibs_app;
    GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ibs_app;
    -- future objects created by whoever runs migrations (today the app user, later ibs_migrator)
    ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ibs_app;
    ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO ibs_app;
    ALTER DEFAULT PRIVILEGES IN SCHEMA app GRANT EXECUTE ON FUNCTIONS TO ibs_app;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_owner')
       AND pg_has_role(current_user, 'ibs_owner', 'MEMBER') THEN
      ALTER DEFAULT PRIVILEGES FOR ROLE ibs_owner IN SCHEMA public
        GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ibs_app;
      ALTER DEFAULT PRIVILEGES FOR ROLE ibs_owner IN SCHEMA public
        GRANT USAGE, SELECT ON SEQUENCES TO ibs_app;
    END IF;
  ELSE
    RAISE NOTICE 'R0 grants: role ibs_app not present yet; run scripts/db/r0_create_roles.sql';
  END IF;

  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_radius') THEN
    GRANT USAGE ON SCHEMA public TO ibs_radius;
    -- only the RADIUS tables that exist in this database
    DECLARE t text;
    BEGIN
      FOREACH t IN ARRAY ARRAY['radcheck','radreply','radusergroup','radgroupcheck','radgroupreply','nas'] LOOP
        IF to_regclass('public.' || t) IS NOT NULL THEN
          EXECUTE format('GRANT SELECT ON public.%I TO ibs_radius', t);
        END IF;
      END LOOP;
      FOREACH t IN ARRAY ARRAY['radacct','radpostauth'] LOOP
        IF to_regclass('public.' || t) IS NOT NULL THEN
          EXECUTE format('GRANT SELECT, INSERT, UPDATE ON public.%I TO ibs_radius', t);
        END IF;
      END LOOP;
      GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ibs_radius;
    END;
  END IF;

  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
    -- reads go through platform views (added with PlatformQueryRepository); schema access only for now
    GRANT USAGE ON SCHEMA public, app TO ibs_readonly_platform;
  END IF;
END $$;
