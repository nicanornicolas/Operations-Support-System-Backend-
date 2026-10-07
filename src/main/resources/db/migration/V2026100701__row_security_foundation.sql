-- Row security, foundation (tenancy step 4). Changes no behaviour: it only (re)defines the
-- helpers the waves call. No table gets row security in this migration.
--
-- The three policy shapes:
--   1. company table      app.secure_tenant_table('t')
--        a company's work sees and changes only its own rows;
--        platform scope (SYSADMIN on "all companies", scheduled reads) sees every row and
--        changes none; work with no company bound sees nothing and changes nothing.
--   2. investor may read  app.allow_investor_read('t', 'investor_id')
--        on top of shape 1: an investor's login reads the rows that carry its investor id.
--   3. read-only support  every secured table can be read (never changed) by
--        ibs_readonly_platform, the support login.
--
-- app.rls_gaps() lists company tables that are not fully secured. Report-only for now.

CREATE OR REPLACE FUNCTION app.is_investor() RETURNS boolean
LANGUAGE sql STABLE AS
$$ SELECT COALESCE(current_setting('app.scope', true), '') = 'INVESTOR' $$;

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
END $$;

-- Shape 2. Call after app.secure_tenant_table.
CREATE OR REPLACE PROCEDURE app.allow_investor_read(IN p_table regclass, IN p_investor_column name)
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        RETURN;
    END IF;
    EXECUTE format('DROP POLICY IF EXISTS investor_select ON %s', p_table);
    EXECUTE format($p$CREATE POLICY investor_select ON %s FOR SELECT TO ibs_app
        USING ((SELECT app.is_investor()) AND %I = (SELECT app.investor_id()))$p$, p_table, p_investor_column);
END $$;

-- The way back for one table (the application's own company checks stay in force).
CREATE OR REPLACE PROCEDURE app.unsecure_tenant_table(IN p_table regclass)
LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('ALTER TABLE %s NO FORCE ROW LEVEL SECURITY', p_table);
    EXECUTE format('ALTER TABLE %s DISABLE ROW LEVEL SECURITY', p_table);
END $$;

-- Company tables that are not fully secured yet. Empty when row security is complete.
CREATE OR REPLACE FUNCTION app.rls_gaps() RETURNS TABLE (table_name text, problem text)
LANGUAGE sql STABLE AS $$
    SELECT c.relname::text,
           CASE
               WHEN NOT a.attnotnull           THEN 'company column is optional'
               WHEN NOT c.relrowsecurity       THEN 'row security is off'
               WHEN NOT c.relforcerowsecurity  THEN 'row security is not forced'
               ELSE 'policy missing: ' || (
                   SELECT string_agg(p.name, ', ')
                     FROM unnest(ARRAY['tenant_select', 'tenant_insert', 'tenant_update', 'tenant_delete']) AS p(name)
                    WHERE NOT EXISTS (SELECT 1 FROM pg_policy pol WHERE pol.polrelid = c.oid AND pol.polname = p.name))
           END
      FROM pg_class c
      JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
      JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped
     WHERE c.relkind IN ('r', 'p')
       AND c.relname NOT LIKE '\_%'
       AND (NOT a.attnotnull OR NOT c.relrowsecurity OR NOT c.relforcerowsecurity
            OR (SELECT count(*) FROM pg_policy pol WHERE pol.polrelid = c.oid
                 AND pol.polname IN ('tenant_select', 'tenant_insert', 'tenant_update', 'tenant_delete')) < 4)
     ORDER BY 1
$$;
