-- Row security wave 2: payments. NOT a Flyway migration yet (rehearsal copy only).
-- It becomes a migration when the wave is released; give it the next free version then.
CALL app.secure_tenant_table('payment_accounts');
CALL app.secure_tenant_table('payment_intents');
CALL app.secure_tenant_table('service_orders');
CALL app.secure_tenant_table('trigger_payments');
CALL app.secure_tenant_table('pppoe_payments');
CALL app.secure_tenant_table('mpesa_reconciliation_entry');
CALL app.secure_optional_tenant_table('mpesa_transaction_status_audit');
CALL app.secure_optional_tenant_table('payment_gateway_events');
