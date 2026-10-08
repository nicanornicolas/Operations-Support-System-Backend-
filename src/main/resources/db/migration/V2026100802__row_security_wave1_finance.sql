-- Row security, wave 1: finance (tenancy step 4).
--
-- From this migration on the database itself returns only the caller's company's rows from
-- these tables, whatever the application asks:
--   a company's work     sees and changes only its own rows
--   platform scope       (SYSADMIN on "all companies", scheduled reads) sees all, changes none
--   an investor's login  reads the ledger entries credited to that investor
--   no company bound     sees nothing, changes nothing
--
-- Rehearsed 2026-10-07 on the production copy with the application running as ibs_app.
-- Work that reaches the database with no company on production (TENANCY_UNBOUND, checked
-- 2026-10-07: start-up, sign-in, public branding, hotspot portal) touches none of these tables.
--
-- The way back for one table, no deploy needed (the application's own checks stay in force):
--   CALL app.unsecure_tenant_table('account_postings');

CALL app.secure_tenant_table('account_postings');
CALL app.allow_investor_read('account_postings', 'investor_id');
CALL app.secure_tenant_table('expenses');
CALL app.secure_tenant_table('invoices');
CALL app.secure_tenant_table('statements');
CALL app.secure_tenant_table('refunds');
CALL app.secure_tenant_table('write_offs');
CALL app.secure_tenant_table('service_credits');
