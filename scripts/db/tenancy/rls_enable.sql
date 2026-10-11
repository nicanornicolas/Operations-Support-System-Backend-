-- Row security, switched on (or off) in batches.            scripts/db/tenancy/rls_enable.sql
--
-- Uses the team's helpers from the migrations:
--   app.secure_tenant_table(t)           company tables (tenant_id mandatory)
--   app.secure_optional_tenant_table(t)  tables where a row may belong to no company
--   app.allow_investor_read(t, col)      investors read the rows that carry their investor id
--   app.unsecure_tenant_table(t)         the way back
--
-- Run as a SUPERUSER (or ibs_migrator after d3_transfer_ownership.sql), with psql:
--   psql ... -v batch=finance -v action=enable -f rls_enable.sql
--   psql ... -v batch=finance -v action=disable -f rls_enable.sql
--
-- batch:  finance | setup | network | customers | payments | optional | radius | audit | all
-- Order to switch on (test the app after each): finance, setup, network, customers, payments,
-- optional, radius, audit.   "all" = every batch at once.
-- Safe to run again. Changes rules and grants only; no data is read or changed.
\set ON_ERROR_STOP on
SELECT set_config('ibs.rls_batch',  :'batch',  false);
SELECT set_config('ibs.rls_action', :'action', false);

DO $$
DECLARE
    v_batch  text := current_setting('ibs.rls_batch');
    v_action text := current_setting('ibs.rls_action');
    -- company tables, by area
    b_finance   text[] := ARRAY['account_postings','expenses','invoices','statements','refunds',
                                'write_offs','service_credits'];
    b_setup     text[] := ARRAY['locations','stations','net_packages','pppoe_packages',
                                'session_accounting_policies','revenue_share_rules','tenant_settings',
                                'tenant_role_permissions','tenant_network_blocks','payment_accounts',
                                'voucher_batches','voucher_idempotency_keys','platform_fee_entries',
                                'company_investors','investor_agreements','investor_billing_snapshots',
                                'router_ownership_history','service_entitlements','service_orders'];
    b_network   text[] := ARRAY['network_routers','network_device','network_ip_pool','network_credentials',
                                'network_outages','router_health_snapshots','provisioning_sessions',
                                'device_mac_history'];
    b_customers text[] := ARRAY['customers','customer_devices','customer_notes','subscribers',
                                'pppoe_accounts','pppoe_alert_configs','pppoe_subscriptions',
                                'tickets','ticket_comments','sms_messages','asset_item'];
    b_payments  text[] := ARRAY['trigger_payments','pppoe_payments','payment_intents',
                                'mpesa_reconciliation_entry','hotspot_session'];
    b_audit     text[] := ARRAY['audit_log'];
    -- a row may legitimately have no company
    b_optional  text[] := ARRAY['users','mpesa_transaction_status_audit','payment_gateway_events'];
    -- written directly by FreeRADIUS (role ibs_radius), company optional
    b_radius    text[] := ARRAY['radcheck','radreply','radusergroup','radacct','radpostauth',
                                'nas','pppoe_radius_logs'];
    -- investors read their own rows in these tables (table, investor column)
    investor_tables text[][] := ARRAY[['account_postings','investor_id'],['company_investors','investor_id'],
                                      ['investor_agreements','investor_id'],
                                      ['investor_billing_snapshots','investor_id'],
                                      ['router_ownership_history','investor_id'],
                                      ['platform_fee_entries','investor_id']];
    t text;
    std text[] := '{}';
    opt text[] := '{}';
    rad text[] := '{}';
    i int;
    n int := 0;
BEGIN
    IF v_action NOT IN ('enable', 'disable') THEN
        RAISE EXCEPTION 'action must be enable or disable, got %', v_action;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        RAISE EXCEPTION 'role ibs_app does not exist: run scripts/db/r0_create_roles.sql first';
    END IF;

    CASE v_batch
        WHEN 'finance'   THEN std := b_finance;
        WHEN 'setup'     THEN std := b_setup;
        WHEN 'network'   THEN std := b_network;
        WHEN 'customers' THEN std := b_customers;
        WHEN 'payments'  THEN std := b_payments;
        WHEN 'audit'     THEN std := b_audit;
        WHEN 'optional'  THEN opt := b_optional;
        WHEN 'radius'    THEN rad := b_radius;
        WHEN 'all'       THEN std := b_finance || b_setup || b_network || b_customers || b_payments || b_audit;
                              opt := b_optional; rad := b_radius;
        ELSE RAISE EXCEPTION 'unknown batch %', v_batch;
    END CASE;

    -- skip tables this database does not have, or that have no company column (yet)
    FOREACH t IN ARRAY std || opt || rad LOOP
        IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                        WHERE table_schema = 'public' AND table_name = t AND column_name = 'tenant_id') THEN
            RAISE NOTICE 'skipped %: table or its tenant_id column does not exist', t;
        END IF;
    END LOOP;
    std := ARRAY(SELECT x FROM unnest(std) x WHERE EXISTS (SELECT 1 FROM information_schema.columns
                  WHERE table_schema = 'public' AND table_name = x AND column_name = 'tenant_id'));
    opt := ARRAY(SELECT x FROM unnest(opt) x WHERE EXISTS (SELECT 1 FROM information_schema.columns
                  WHERE table_schema = 'public' AND table_name = x AND column_name = 'tenant_id'));
    rad := ARRAY(SELECT x FROM unnest(rad) x WHERE EXISTS (SELECT 1 FROM information_schema.columns
                  WHERE table_schema = 'public' AND table_name = x AND column_name = 'tenant_id'));

    IF v_action = 'disable' THEN
        FOREACH t IN ARRAY std || opt || rad LOOP
            CALL app.unsecure_tenant_table(t::regclass);
            n := n + 1;
        END LOOP;
        RAISE NOTICE 'RLS disabled on % table(s) of batch %', n, v_batch;
        RETURN;
    END IF;

    FOREACH t IN ARRAY std LOOP
        CALL app.secure_tenant_table(t::regclass);
        n := n + 1;
    END LOOP;

    FOREACH t IN ARRAY opt || rad LOOP
        CALL app.secure_optional_tenant_table(t::regclass);
        n := n + 1;
    END LOOP;

    -- FreeRADIUS logs in as ibs_radius: it must keep seeing every RADIUS row
    FOREACH t IN ARRAY rad LOOP
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_radius') THEN
            EXECUTE format('DROP POLICY IF EXISTS radius_server ON %I', t);
            EXECUTE format('CREATE POLICY radius_server ON %I FOR ALL TO ibs_radius USING (true) WITH CHECK (true)', t);
        END IF;
    END LOOP;

    -- investors read the rows of their own investor id
    FOR i IN 1 .. array_length(investor_tables, 1) LOOP
        IF investor_tables[i][1] = ANY (std)
           AND EXISTS (SELECT 1 FROM information_schema.columns
                        WHERE table_schema = 'public' AND table_name = investor_tables[i][1]
                          AND column_name = investor_tables[i][2]) THEN
            CALL app.allow_investor_read(investor_tables[i][1]::regclass, investor_tables[i][2]);
        END IF;
    END LOOP;

    RAISE NOTICE 'RLS enabled on % table(s) of batch %', n, v_batch;
END $$;

-- What is still open
SELECT count(*) AS tables_still_open FROM app.rls_gaps();