-- D3 (step 3b): hand the schema to ibs_owner so the application can stop connecting as a
-- privileged user.
--
-- Before: every table, sequence, view, type and function belongs to the user the
-- application connects as (a superuser in production), so row security could never apply.
-- After:  everything in schemas public and app belongs to ibs_owner (which cannot log in);
--         ibs_migrator (member of ibs_owner) runs migrations; ibs_app only reads and writes rows.
--
-- Run ONCE per database, as a superuser, AFTER the roles exist (r0_create_roles.sql or
-- r0_create_roles_pgadmin.sql) and BEFORE switching the application's database user.
-- One statement: works in pgAdmin (F5) and psql. Safe to run again: it only touches what
-- is not yet owned by ibs_owner. Objects that belong to an extension are left alone.
-- It changes owners and grants only; no data is read or changed.

DO $$
DECLARE
    obj record;
    moved int := 0;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_owner')
       OR NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app')
       OR NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_migrator') THEN
        RAISE EXCEPTION 'Create the roles first (scripts/db/r0_create_roles_pgadmin.sql): ibs_owner, ibs_app, ibs_migrator';
    END IF;

    -- tables, partitioned tables, views, materialized views, sequences
    FOR obj IN
        SELECT c.oid::regclass AS name,
               CASE c.relkind WHEN 'S' THEN 'SEQUENCE' WHEN 'v' THEN 'VIEW' WHEN 'm' THEN 'MATERIALIZED VIEW' ELSE 'TABLE' END AS kind
          FROM pg_class c
          JOIN pg_namespace ns ON ns.oid = c.relnamespace
         WHERE ns.nspname IN ('public', 'app')
           AND c.relkind IN ('r', 'p', 'v', 'm', 'S')
           AND c.relowner <> (SELECT oid FROM pg_roles WHERE rolname = 'ibs_owner')
           AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = c.oid AND d.deptype = 'e')
           -- a sequence owned by a table column follows its table
           AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = c.oid AND d.deptype = 'a' AND c.relkind = 'S')
         ORDER BY CASE c.relkind WHEN 'S' THEN 2 ELSE 1 END
    LOOP
        EXECUTE format('ALTER %s %s OWNER TO ibs_owner', obj.kind, obj.name);
        moved := moved + 1;
    END LOOP;

    -- functions and procedures
    FOR obj IN
        SELECT p.oid::regprocedure AS name, CASE p.prokind WHEN 'p' THEN 'PROCEDURE' ELSE 'FUNCTION' END AS kind
          FROM pg_proc p
          JOIN pg_namespace ns ON ns.oid = p.pronamespace
         WHERE ns.nspname IN ('public', 'app')
           AND p.prokind IN ('f', 'p')
           AND p.proowner <> (SELECT oid FROM pg_roles WHERE rolname = 'ibs_owner')
           AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = p.oid AND d.deptype = 'e')
    LOOP
        EXECUTE format('ALTER %s %s OWNER TO ibs_owner', obj.kind, obj.name);
        moved := moved + 1;
    END LOOP;

    -- enum and domain types (row types of tables follow their table)
    FOR obj IN
        SELECT t.oid::regtype AS name, CASE t.typtype WHEN 'd' THEN 'DOMAIN' ELSE 'TYPE' END AS kind
          FROM pg_type t
          JOIN pg_namespace ns ON ns.oid = t.typnamespace
         WHERE ns.nspname IN ('public', 'app')
           AND t.typtype IN ('e', 'd')
           AND t.typowner <> (SELECT oid FROM pg_roles WHERE rolname = 'ibs_owner')
           AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.objid = t.oid AND d.deptype = 'e')
    LOOP
        EXECUTE format('ALTER %s %s OWNER TO ibs_owner', obj.kind, obj.name);
        moved := moved + 1;
    END LOOP;

    ALTER SCHEMA app OWNER TO ibs_owner;

    -- what each user may do
    GRANT USAGE, CREATE ON SCHEMA public, app TO ibs_migrator;
    GRANT USAGE ON SCHEMA public, app TO ibs_app;
    GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ibs_app;
    GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ibs_app;
    GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA app TO ibs_app;
    GRANT EXECUTE ON ALL PROCEDURES IN SCHEMA app TO ibs_migrator;
    -- the migration history is written by the migrator only
    REVOKE INSERT, UPDATE, DELETE ON flyway_schema_history FROM ibs_app;

    -- tables created by later migrations (as ibs_migrator or ibs_owner) are covered automatically
    ALTER DEFAULT PRIVILEGES FOR ROLE ibs_migrator IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ibs_app;
    ALTER DEFAULT PRIVILEGES FOR ROLE ibs_migrator IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO ibs_app;
    ALTER DEFAULT PRIVILEGES FOR ROLE ibs_owner    IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ibs_app;
    ALTER DEFAULT PRIVILEGES FOR ROLE ibs_owner    IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO ibs_app;
    ALTER DEFAULT PRIVILEGES FOR ROLE ibs_migrator IN SCHEMA app    GRANT EXECUTE ON FUNCTIONS TO ibs_app;
    ALTER DEFAULT PRIVILEGES FOR ROLE ibs_owner    IN SCHEMA app    GRANT EXECUTE ON FUNCTIONS TO ibs_app;

    RAISE NOTICE 'D3: % object(s) now owned by ibs_owner', moved;
END $$;
