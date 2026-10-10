-- Row security, wave 5: investors and the platform fee book (tenancy step 4).
--
-- Rehearsed 2026-10-09 on the production copy as ibs_app with waves 1 to 5 secured: investor
-- registered from "all companies", agreement inside a company, router assigned by the
-- company admin, month-end statement and its fee charge, fee payment and fee terms from "all
-- companies", standing refresh, lists per company, the investor's own routers, agreements,
-- statements and fees; on/off comparison of 13 screens for 5 callers; production-like start.
-- Needs, live on production: CompanyWork (fee and register writes run under their company),
-- TENANCY_COMPANY_REQUIRED_WRITES=ENFORCE (confirmed 2026-10-10).
--
-- The way back for one table, no deploy needed:
--   CALL app.unsecure_tenant_table('investor_agreements');
-- and for the register:  ALTER TABLE investors NO FORCE ROW LEVEL SECURITY;
--                        ALTER TABLE investors DISABLE ROW LEVEL SECURITY;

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
