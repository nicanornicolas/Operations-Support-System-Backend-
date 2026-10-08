-- Row security: views over secured tables must run as the caller.
--
-- Found on production 2026-10-08, the day finance row security went live: the trial balance
-- and the chart-of-accounts balances were empty for every user. They read the view
-- v_account_balance, and a view is read with its owner's rights. The owner has no policy on
-- account_postings, so the view returned nothing. (Ledger entries, payments and revenue were
-- not affected: they read the table directly.)
--
-- 1. v_account_balance now runs with the caller's rights and company (security_invoker).
-- 2. app.secure_tenant_table does the same for every view that reads a table it secures,
--    so later waves cannot repeat this.

CREATE OR REPLACE PROCEDURE app.views_follow_caller(IN p_table regclass)
LANGUAGE plpgsql AS $$
DECLARE
    v record;
BEGIN
    FOR v IN
        SELECT DISTINCT c.oid::regclass AS view_name
          FROM pg_depend d
          JOIN pg_rewrite r ON r.oid = d.objid AND d.classid = 'pg_rewrite'::regclass
          JOIN pg_class c ON c.oid = r.ev_class AND c.relkind = 'v'
         WHERE d.refclassid = 'pg_class'::regclass AND d.refobjid = p_table AND c.oid <> p_table
    LOOP
        EXECUTE format('ALTER VIEW %s SET (security_invoker = true)', v.view_name);
        RAISE NOTICE 'ROW_SECURITY view % now runs as the caller (reads %)', v.view_name, p_table;
    END LOOP;
END $$;

CREATE OR REPLACE PROCEDURE app.secure_tenant_table(IN p_table regclass)
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        RAISE NOTICE 'ROW_SECURITY skipped table=% reason=role ibs_app does not exist (run scripts/db/r0_create_roles.sql)', p_table;
        RETURN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = p_table AND attname = 'tenant_id'
                                                AND NOT attisdropped AND attnotnull) THEN
        RAISE EXCEPTION 'ROW_SECURITY refused table=%: its company column is missing or not mandatory', p_table;
    END IF;

    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', p_table);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', p_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_select ON %s', p_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_insert ON %s', p_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_update ON %s', p_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_delete ON %s', p_table);
    EXECUTE format('DROP POLICY IF EXISTS support_select ON %s', p_table);

    EXECUTE format($p$CREATE POLICY tenant_select ON %s FOR SELECT TO ibs_app
        USING (tenant_id = (SELECT app.tenant_id()) OR (SELECT app.is_platform()))$p$, p_table);
    EXECUTE format($p$CREATE POLICY tenant_insert ON %s FOR INSERT TO ibs_app
        WITH CHECK (tenant_id = (SELECT app.tenant_id()))$p$, p_table);
    EXECUTE format($p$CREATE POLICY tenant_update ON %s FOR UPDATE TO ibs_app
        USING (tenant_id = (SELECT app.tenant_id()))
        WITH CHECK (tenant_id = (SELECT app.tenant_id()))$p$, p_table);
    EXECUTE format($p$CREATE POLICY tenant_delete ON %s FOR DELETE TO ibs_app
        USING (tenant_id = (SELECT app.tenant_id()))$p$, p_table);

    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        EXECUTE format('CREATE POLICY support_select ON %s FOR SELECT TO ibs_readonly_platform USING (true)', p_table);
    END IF;

    -- A view is read with its OWNER's rights unless told otherwise, and the owner has no
    -- policy on a secured table: the view would come back empty for everyone. Every view
    -- that reads this table is switched to run with the caller's rights and company.
    CALL app.views_follow_caller(p_table);
END $$;

-- Tables already secured: finance (wave 1) and tenant_role_permissions.
DO $$
DECLARE
    t record;
BEGIN
    FOR t IN SELECT c.oid::regclass AS table_name FROM pg_class c
              WHERE c.relnamespace = 'public'::regnamespace AND c.relkind = 'r' AND c.relrowsecurity
    LOOP
        CALL app.views_follow_caller(t.table_name);
    END LOOP;
END $$;
