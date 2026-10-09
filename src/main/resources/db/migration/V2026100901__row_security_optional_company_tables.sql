-- Row security: the shape for tables whose company is optional by design
-- (mpesa_transaction_status_audit, payment_gateway_events: evidence for a reference that
-- matches no payment has no company, see V2026100604).
--
--   a row WITH a company      behaves like any company table: its company sees and changes
--                             it, platform scope reads it
--   a row WITHOUT a company   is read and written in platform scope only
--   no company bound          sees nothing, changes nothing
--
-- Defines the helper only; no table is secured by this migration.

CREATE OR REPLACE PROCEDURE app.secure_optional_tenant_table(IN p_table regclass)
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        RAISE NOTICE 'ROW_SECURITY skipped table=% reason=role ibs_app does not exist (run scripts/db/r0_create_roles.sql)', p_table;
        RETURN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = p_table AND attname = 'tenant_id' AND NOT attisdropped) THEN
        RAISE EXCEPTION 'ROW_SECURITY refused table=%: it has no company column', p_table;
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
        WITH CHECK (tenant_id = (SELECT app.tenant_id())
                    OR (tenant_id IS NULL AND (SELECT app.is_platform())))$p$, p_table);
    EXECUTE format($p$CREATE POLICY tenant_update ON %s FOR UPDATE TO ibs_app
        USING (tenant_id = (SELECT app.tenant_id()) OR (tenant_id IS NULL AND (SELECT app.is_platform())))
        WITH CHECK (tenant_id = (SELECT app.tenant_id()) OR (tenant_id IS NULL AND (SELECT app.is_platform())))$p$, p_table);
    EXECUTE format($p$CREATE POLICY tenant_delete ON %s FOR DELETE TO ibs_app
        USING (tenant_id = (SELECT app.tenant_id()) OR (tenant_id IS NULL AND (SELECT app.is_platform())))$p$, p_table);

    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        EXECUTE format('CREATE POLICY support_select ON %s FOR SELECT TO ibs_readonly_platform USING (true)', p_table);
    END IF;
    CALL app.views_follow_caller(p_table);
END $$;

-- app.rls_gaps(): a table that is optional by design is complete once it is secured.
CREATE OR REPLACE FUNCTION app.rls_gaps() RETURNS TABLE (table_name text, problem text)
LANGUAGE sql STABLE AS $$
    SELECT c.relname::text,
           CASE
               WHEN NOT a.attnotnull AND NOT c.relrowsecurity THEN 'company column is optional'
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
       AND (NOT c.relrowsecurity OR NOT c.relforcerowsecurity
            OR (SELECT count(*) FROM pg_policy pol WHERE pol.polrelid = c.oid
                 AND pol.polname IN ('tenant_select', 'tenant_insert', 'tenant_update', 'tenant_delete')) < 4)
     ORDER BY 1
$$;
