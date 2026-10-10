-- Row security wave 3: customers and their services. NOT a Flyway migration yet
-- (rehearsal copy only). Accounts (users) are in wave3_accounts.sql.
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
