-- =============================================================================
-- Merge the old BeeSmart company (CMP-BSM-001, inactive) into the real one (CMP-BST-001)
-- and retire the old row (owner decision 2026-10-04).
--
-- Production holds under CMP-BSM-001: 1 location, 1 station, 1 router and that router's
-- health snapshots. Under CMP-BST-001: only its settings row.
--
-- Company-aware foreign keys (V2026093007) forbid a child and its parent belonging to
-- different companies, and they are checked at the end of each statement. Moving a parent
-- and its children table by table would therefore fail in either order, so EVERY
-- company-owned table is moved in ONE statement (one data-modifying CTE per table).
--
-- Self-guarding and idempotent: no-op when CMP-BSM-001 is already gone; nothing changes
-- when CMP-BST-001 does not exist; the old company is deleted only when nothing references
-- it any more.
-- =============================================================================

DO $$
DECLARE
    old_code constant text := 'CMP-BSM-001';
    new_code constant text := 'CMP-BST-001';
    old_id uuid := app.company_id_for_code(old_code);
    new_id uuid := app.company_id_for_code(new_code);
    t record;
    ctes text := '';
    sums text := '';
    n int := 0;
    moved bigint;
    remaining bigint := 0;
    cnt bigint;
BEGIN
    IF old_id IS NULL THEN
        RAISE NOTICE 'beesmart merge: % not present, nothing to do', old_code;
    ELSIF new_id IS NULL THEN
        RAISE WARNING 'beesmart merge: % does not exist; % left untouched', new_code, old_code;
    ELSE
        -- one CTE per company-owned table; legacy company_id kept in step with tenant_id
        FOR t IN
            SELECT c.relname AS tbl,
                   (SELECT a2.atttypid::regtype::text FROM pg_attribute a2
                     WHERE a2.attrelid = c.oid AND a2.attname = 'company_id' AND NOT a2.attisdropped) AS company_type
              FROM pg_class c
              JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
              JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped
             WHERE c.relkind = 'r' AND c.relname <> 'tenant_settings'
             ORDER BY c.relname
        LOOP
            n := n + 1;
            ctes := ctes || CASE WHEN n > 1 THEN ', ' ELSE '' END
                 || format('m%s AS (UPDATE public.%I SET tenant_id = $2%s WHERE tenant_id = $1 RETURNING 1)',
                           n, t.tbl,
                           CASE WHEN t.company_type = 'uuid' THEN ', company_id = $2'
                                WHEN t.company_type IS NOT NULL THEN ', company_id = $3'
                                ELSE '' END);
            sums := sums || CASE WHEN n > 1 THEN ' + ' ELSE '' END || format('(SELECT count(*) FROM m%s)', n);
        END LOOP;

        EXECUTE 'WITH ' || ctes || ' SELECT ' || sums INTO moved USING old_id, new_id, new_code;
        RAISE NOTICE 'beesmart merge: % row(s) moved from % to %', moved, old_code, new_code;

        -- anything still pointing at the old company? (other environments may differ)
        FOR t IN
            SELECT c.relname AS tbl
              FROM pg_class c
              JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
              JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped
             WHERE c.relkind = 'r' AND c.relname <> 'tenant_settings'
        LOOP
            EXECUTE format('SELECT count(*) FROM public.%I WHERE tenant_id = $1', t.tbl) INTO cnt USING old_id;
            remaining := remaining + cnt;
        END LOOP;

        IF remaining > 0 THEN
            RAISE WARNING 'beesmart merge: % row(s) still belong to %; company kept', remaining, old_code;
        ELSE
            UPDATE _tenant_quarantine SET resolved_tenant_id = new_id WHERE resolved_tenant_id = old_id;
            DELETE FROM tenant_settings WHERE tenant_id = old_id;
            BEGIN
                DELETE FROM companies WHERE id = old_id;
                RAISE NOTICE 'beesmart merge: retired company %', old_code;
            EXCEPTION WHEN foreign_key_violation THEN
                RAISE WARNING 'beesmart merge: % is still referenced (%); company kept', old_code, SQLERRM;
            END;
        END IF;
    END IF;

    -- the real BeeSmart takes the plain slug once it is free
    IF new_id IS NOT NULL
       AND NOT EXISTS (SELECT 1 FROM companies WHERE slug = 'beesmart' AND id <> new_id) THEN
        UPDATE companies SET slug = 'beesmart' WHERE id = new_id AND slug IS DISTINCT FROM 'beesmart';
    END IF;
END $$;
