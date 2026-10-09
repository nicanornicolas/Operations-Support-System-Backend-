-- Row security: an investor reads the routers they own, and what hangs off them.
--
-- app.allow_investor_read (V2026100701) covers tables that carry the investor id themselves
-- (ledger entries, the investor's own account). Network tables do not: a router is the
-- investor's because of a row in router_ownership_history. This adds the second form: the
-- rows an investor's login may read are named by a condition.
--
-- Defines the helper only; no table is secured by this migration.

CREATE OR REPLACE PROCEDURE app.allow_investor_read_where(IN p_table regclass, IN p_condition text)
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        RETURN;
    END IF;
    EXECUTE format('DROP POLICY IF EXISTS investor_select ON %s', p_table);
    EXECUTE format('CREATE POLICY investor_select ON %s FOR SELECT TO ibs_app USING ((SELECT app.is_investor()) AND (%s))',
                   p_table, p_condition);
END $$;
