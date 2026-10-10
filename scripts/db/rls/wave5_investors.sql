-- Row security wave 5: investors and the platform fee book. NOT a Flyway migration yet
-- (rehearsal copy only).
--
-- Company tables: each company sees its own; platform scope reads all; an investor's login
-- reads the rows that are theirs.
CALL app.secure_tenant_table('company_investors');
CALL app.allow_investor_read('company_investors', 'investor_id');
CALL app.secure_tenant_table('investor_agreements');
CALL app.allow_investor_read('investor_agreements', 'investor_id');
CALL app.secure_tenant_table('revenue_share_rules');
CALL app.allow_investor_read_where('revenue_share_rules',
    'EXISTS (SELECT 1 FROM public.investor_agreements a WHERE a.id = revenue_share_rules.agreement_id)');
CALL app.secure_tenant_table('router_ownership_history');
CALL app.allow_investor_read('router_ownership_history', 'investor_id');
CALL app.secure_tenant_table('investor_billing_snapshots');
CALL app.allow_investor_read('investor_billing_snapshots', 'investor_id');
CALL app.secure_tenant_table('platform_fee_entries');
CALL app.allow_investor_read('platform_fee_entries', 'investor_id');

-- The investor register belongs to the platform (one investor may work with several
-- companies), so it has no company column and gets its own rules:
--   platform scope (SYSADMIN)   reads and writes every investor
--   a company                   reads the investors linked to it, writes none
--   an investor's login         reads its own record
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        RETURN;
    END IF;
    ALTER TABLE investors ENABLE ROW LEVEL SECURITY;
    ALTER TABLE investors FORCE ROW LEVEL SECURITY;
    DROP POLICY IF EXISTS investors_select ON investors;
    DROP POLICY IF EXISTS investors_write ON investors;
    DROP POLICY IF EXISTS support_select ON investors;
    CREATE POLICY investors_select ON investors FOR SELECT TO ibs_app USING (
        (SELECT app.is_platform())
        OR id = (SELECT app.investor_id())
        OR EXISTS (SELECT 1 FROM public.company_investors ci WHERE ci.investor_id = investors.id));
    CREATE POLICY investors_write ON investors FOR ALL TO ibs_app
        USING ((SELECT app.is_platform())) WITH CHECK ((SELECT app.is_platform()));
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_readonly_platform') THEN
        CREATE POLICY support_select ON investors FOR SELECT TO ibs_readonly_platform USING (true);
    END IF;
END $$;
