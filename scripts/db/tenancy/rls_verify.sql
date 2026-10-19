-- Isolation check, run inside the database.                  scripts/db/tenancy/rls_verify.sql
--
-- Acts as the application user (ibs_app) and, for every company table with row security on:
--   1. bound to company A:   counts rows of OTHER companies it can see          -> must be 0
--   2. bound to no company:  counts rows it can see                             -> must be 0
--   3. platform (SYSADMIN):  counts all rows (for information)
--   4. bound to company A:   tries to change rows of company B                  -> must be blocked
-- Run as a SUPERUSER with psql or pgAdmin. Everything happens in one transaction that is
-- rolled back: no data is changed (temporary test companies included).
\set ON_ERROR_STOP on
BEGIN;

-- Fewer than two companies? Add two temporary ones (undone by the ROLLBACK at the end).
INSERT INTO companies (id, code, name, alias, is_active, created_at)
SELECT gen_random_uuid(), 'CMP-' || x || '-901', 'RLS test ' || x, 'rlstest' || lower(x), true, now() + (n || ' sec')::interval
  FROM (VALUES ('ZZA', 1), ('ZZB', 2)) v(x, n)
 WHERE (SELECT count(*) FROM companies) < 2;

CREATE TEMP TABLE rls_result (table_name text, other_company_rows bigint, unbound_rows bigint,
                              platform_rows bigint, cross_write text, verdict text);
GRANT ALL ON rls_result TO ibs_app;

DO $$
DECLARE
    a uuid := (SELECT id FROM companies ORDER BY created_at, id LIMIT 1);
    b uuid := (SELECT id FROM companies ORDER BY created_at DESC, id DESC LIMIT 1);
    t record;
    other bigint; unbound bigint; platform bigint;
    ins text;
BEGIN
    RAISE NOTICE 'company A = %, company B = %', a, b;

    FOR t IN
        SELECT c.relname
          FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace AND n.nspname = 'public'
         WHERE c.relkind IN ('r', 'p') AND c.relrowsecurity
           AND EXISTS (SELECT 1 FROM pg_attribute x WHERE x.attrelid = c.oid AND x.attname = 'tenant_id' AND NOT x.attisdropped)
         ORDER BY 1
    LOOP
        EXECUTE 'SET LOCAL ROLE ibs_app';

        PERFORM set_config('app.scope', 'TENANT', true);
        PERFORM set_config('app.tenant_id', a::text, true);
        PERFORM set_config('app.investor_id', '', true);
        EXECUTE format('SELECT count(*) FROM %I WHERE tenant_id IS DISTINCT FROM $1', t.relname) INTO other USING a;

        PERFORM set_config('app.scope', '', true);
        PERFORM set_config('app.tenant_id', '', true);
        EXECUTE format('SELECT count(*) FROM %I', t.relname) INTO unbound;

        PERFORM set_config('app.scope', 'PLATFORM', true);
        EXECUTE format('SELECT count(*) FROM %I', t.relname) INTO platform;

        -- cross-company write: while bound to A, try to change B's rows
        ins := 'no row of B to try';
        IF b IS DISTINCT FROM a THEN
            PERFORM set_config('app.scope', 'TENANT', true);
            PERFORM set_config('app.tenant_id', a::text, true);
            BEGIN
                EXECUTE format('UPDATE %I SET tenant_id = tenant_id WHERE tenant_id = $1', t.relname) USING b;
                GET DIAGNOSTICS other = ROW_COUNT;   -- reuse: rows of B that A could touch
                ins := CASE WHEN other = 0 THEN 'blocked' ELSE 'LEAK: changed ' || other || ' row(s) of B' END;
            EXCEPTION WHEN insufficient_privilege OR check_violation THEN
                ins := 'blocked';
            END;
            EXECUTE format('SELECT count(*) FROM %I WHERE tenant_id IS DISTINCT FROM $1', t.relname) INTO other USING a;
        END IF;

        EXECUTE 'RESET ROLE';
        INSERT INTO rls_result VALUES (t.relname, other, unbound, platform, ins,
            CASE WHEN other = 0 AND unbound = 0 AND ins NOT LIKE 'LEAK%' THEN 'ok' ELSE 'LEAK' END);
    END LOOP;
END $$;

SELECT verdict, count(*) AS tables FROM rls_result GROUP BY verdict ORDER BY verdict;
SELECT * FROM rls_result WHERE verdict <> 'ok' OR platform_rows > 0 ORDER BY verdict DESC, table_name;
SELECT * FROM app.rls_gaps();

ROLLBACK;