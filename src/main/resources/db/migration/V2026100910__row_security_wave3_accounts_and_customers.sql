-- Row security, wave 3: user accounts, customers and their services (tenancy step 4).
--
-- Rehearsed 2026-10-09 on the production copy with the application as ibs_app: sign-in
-- (customer, investor with and without a company), wrong password counting, staff account
-- administration by SYSADMIN and company admins, the hotspot purchase from a signed router
-- through to the callback and the active session, tickets, voucher batches, the on/off
-- comparison of 20 screens for 5 callers, and a production-like start (production profile,
-- seeder and every scheduled job on) for five minutes with waves 1 to 5 secured.
-- Prerequisites live on production: sign-in bound to the account's company, MAC history one
-- row per company (V2026100906), payments keep their package name (V2026100907),
-- HOTSPOT_ROUTER_ID_MODE=REQUIRE, TENANCY_COMPANY_REQUIRED_WRITES=ENFORCE.
--
-- The way back for one table, no deploy needed:
--   CALL app.unsecure_tenant_table('hotspot_session');

CALL app.secure_optional_tenant_table('users');
CALL app.allow_investor_read('users', 'investor_id');
CALL app.secure_tenant_table('customers');
CALL app.secure_tenant_table('subscribers');
CALL app.secure_tenant_table('customer_devices');
CALL app.secure_tenant_table('customer_notes');
CALL app.secure_tenant_table('device_mac_history');
CALL app.secure_tenant_table('hotspot_session');
CALL app.secure_tenant_table('net_packages');
CALL app.secure_tenant_table('voucher_batches');
CALL app.secure_tenant_table('voucher_idempotency_keys');
CALL app.secure_tenant_table('pppoe_packages');
CALL app.secure_tenant_table('pppoe_accounts');
CALL app.secure_tenant_table('pppoe_subscriptions');
CALL app.secure_tenant_table('pppoe_alert_configs');
CALL app.secure_optional_tenant_table('pppoe_radius_logs');
CALL app.secure_tenant_table('service_entitlements');
CALL app.secure_tenant_table('session_accounting_policies');
CALL app.secure_tenant_table('tickets');
CALL app.secure_tenant_table('ticket_comments');
