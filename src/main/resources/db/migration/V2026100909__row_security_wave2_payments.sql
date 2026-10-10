-- Row security, wave 2: payments (tenancy step 4).
--
-- Rehearsed 2026-10-09 on the production copy with the application running as ibs_app.
-- Prerequisites, met on production 2026-10-09: HOTSPOT_ROUTER_ID_MODE=REQUIRE with no portal
-- request refused in 24 hours (every selling router serves its signed login page); the
-- start-up payment check, company administration addresses and the reconciliation list
-- bound to their company (deployed earlier); V2026100901 (optional-company shape).
--
-- The way back for one table, no deploy needed:
--   CALL app.unsecure_tenant_table('trigger_payments');

CALL app.secure_tenant_table('payment_accounts');
CALL app.secure_tenant_table('payment_intents');
CALL app.secure_tenant_table('service_orders');
CALL app.secure_tenant_table('trigger_payments');
CALL app.secure_tenant_table('pppoe_payments');
CALL app.secure_tenant_table('mpesa_reconciliation_entry');
CALL app.secure_optional_tenant_table('mpesa_transaction_status_audit');
CALL app.secure_optional_tenant_table('payment_gateway_events');
