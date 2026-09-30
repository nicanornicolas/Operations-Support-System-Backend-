-- =============================================================================
-- R1 / M3 — nullable tenant_id on every company-owned table (blueprint 4.3, 13.3).
-- Additive; the application keeps writing company_id and the triggers keep tenant_id in
-- step, so nothing changes for users. Filled for existing rows by M4. Idempotent.
--
-- Classes (owner-confirmed 2026-09-29):
--   code    legacy company_id is a company CODE      -> app.sync_tenant_from_company_code
--   uuid    legacy company_id is companies.id         -> app.sync_tenant_from_company_uuid
--   parent  no company column; tenant comes from a parent row -> app.inherit_tenant_from_parent
-- Not tenant-owned (no column): platform tables (apiuser, jwt_blacklist, otp_tokens,
-- api_idempotency_cache, orphaned_mpesa_callbacks, payment_gateway_events,
-- mpesa_transaction_status_audit, platform_audit_log, notification_providers, app_settings,
-- sys_parameters), global reference (roles, menu_items, role_menu_permissions,
-- chart_of_accounts, regions), RADIUS tables (Network & RADIUS stage) and the legacy
-- tables awaiting the usage audit.
-- Exceptions: users with role INVESTOR keep tenant_id NULL (investors are global parties,
-- linked to companies through company_investors); audit_log stays nullable until R2.
-- =============================================================================

-- Tenant from a parent row: TG_ARGV = (parent_table, parent_key_column, child_fk_column).
CREATE OR REPLACE FUNCTION app.inherit_tenant_from_parent() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    fk_value text;
    parent_tenant uuid;
BEGIN
    IF NEW.tenant_id IS NULL THEN
        fk_value := to_jsonb(NEW) ->> TG_ARGV[2];
        IF fk_value IS NOT NULL THEN
            EXECUTE format('SELECT tenant_id FROM public.%I WHERE %I::text = $1 LIMIT 1', TG_ARGV[0], TG_ARGV[1])
               INTO parent_tenant USING fk_value;
            NEW.tenant_id := parent_tenant;
        END IF;
        IF NEW.tenant_id IS NULL THEN
            NEW.tenant_id := app.tenant_id();
        END IF;
    END IF;
    RETURN NEW;
END $$;

-- device_mac_history has no foreign key: the tenant is the single company whose hotspot
-- sessions used that MAC. Ambiguous or unknown MACs stay NULL (quarantined by the backfill).
CREATE OR REPLACE FUNCTION app.tenant_for_mac(p_mac text) RETURNS uuid
LANGUAGE plpgsql STABLE AS $$     -- plpgsql: body checked at run time (tenant_id is added below)
DECLARE
    result uuid;
BEGIN
    SELECT CASE WHEN count(DISTINCT hs.tenant_id) = 1 THEN min(hs.tenant_id::text)::uuid END
      INTO result
      FROM public.hotspot_session hs
     WHERE p_mac IS NOT NULL AND upper(hs.mac_address) = upper(p_mac) AND hs.tenant_id IS NOT NULL;
    RETURN result;
END $$;

CREATE OR REPLACE FUNCTION app.inherit_tenant_for_device_mac() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NULL THEN
        NEW.tenant_id := COALESCE(app.tenant_for_mac(NEW.mac_address), app.tenant_id());
    END IF;
    RETURN NEW;
END $$;

DO $$
DECLARE
    code_tables text[] := ARRAY[
        'account_postings','asset_item','audit_log','customer_notes','customers','expenses',
        'hotspot_session','invoices','locations','net_packages','network_device','network_ip_pool',
        'network_outages','network_routers','pppoe_accounts','provisioning_sessions','refunds',
        'service_credits','session_accounting_policies','sms_messages','statements','subscribers',
        'tickets','trigger_payments','users','voucher_batches','voucher_idempotency_keys','write_offs'];
    uuid_tables text[] := ARRAY[
        'investor_agreements','investor_billing_snapshots','payment_accounts','payment_intents',
        'service_entitlements','service_orders'];
    -- child, parent, parent key, child fk
    parent_links text[][] := ARRAY[
        ['stations',                 'locations',           'idxno',               'location_idxno'],
        ['customer_devices',         'customers',           'idxno',               'customer_idxno'],
        ['pppoe_subscriptions',      'pppoe_accounts',      'id',                  'account_id'],
        ['pppoe_payments',           'pppoe_subscriptions', 'id',                  'subscription_id'],
        ['router_ownership_history', 'network_routers',     'idxno',               'router_id'],
        ['router_health_snapshots',  'network_routers',     'idxno',               'router_id'],
        ['revenue_share_rules',      'investor_agreements', 'id',                  'agreement_id'],
        ['ticket_comments',          'tickets',             'idxno',               'ticket_id'],
        ['pppoe_alert_configs',      'customers',           'customer_id',         'customer_id'],
        ['mpesa_reconciliation_entry','trigger_payments',   'checkout_request_id', 'checkout_request_id']];
    t text;
    i int;
BEGIN
    FOREACH t IN ARRAY code_tables || uuid_tables || ARRAY['device_mac_history','pppoe_packages'] LOOP
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        EXECUTE format('ALTER TABLE public.%I ADD COLUMN IF NOT EXISTS tenant_id UUID REFERENCES companies(id)', t);
        EXECUTE format('CREATE INDEX IF NOT EXISTS %I ON public.%I (tenant_id)', 'idx_' || t || '_tenant_id', t);
    END LOOP;
    FOR i IN 1 .. array_length(parent_links, 1) LOOP
        t := parent_links[i][1];
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        EXECUTE format('ALTER TABLE public.%I ADD COLUMN IF NOT EXISTS tenant_id UUID REFERENCES companies(id)', t);
        EXECUTE format('CREATE INDEX IF NOT EXISTS %I ON public.%I (tenant_id)', 'idx_' || t || '_tenant_id', t);
    END LOOP;

    FOREACH t IN ARRAY code_tables LOOP
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        EXECUTE format('DROP TRIGGER IF EXISTS trg_sync_tenant ON public.%I', t);
        EXECUTE format('CREATE TRIGGER trg_sync_tenant BEFORE INSERT OR UPDATE ON public.%I
                        FOR EACH ROW EXECUTE FUNCTION app.sync_tenant_from_company_code()', t);
    END LOOP;
    FOREACH t IN ARRAY uuid_tables LOOP
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        EXECUTE format('DROP TRIGGER IF EXISTS trg_sync_tenant ON public.%I', t);
        EXECUTE format('CREATE TRIGGER trg_sync_tenant BEFORE INSERT OR UPDATE ON public.%I
                        FOR EACH ROW EXECUTE FUNCTION app.sync_tenant_from_company_uuid()', t);
    END LOOP;
    FOR i IN 1 .. array_length(parent_links, 1) LOOP
        t := parent_links[i][1];
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        EXECUTE format('DROP TRIGGER IF EXISTS trg_inherit_tenant ON public.%I', t);
        EXECUTE format('CREATE TRIGGER trg_inherit_tenant BEFORE INSERT OR UPDATE ON public.%I
                        FOR EACH ROW EXECUTE FUNCTION app.inherit_tenant_from_parent(%L, %L, %L)',
                       t, parent_links[i][2], parent_links[i][3], parent_links[i][4]);
    END LOOP;
    IF to_regclass('public.device_mac_history') IS NOT NULL THEN
        DROP TRIGGER IF EXISTS trg_inherit_tenant ON public.device_mac_history;
        CREATE TRIGGER trg_inherit_tenant BEFORE INSERT OR UPDATE ON public.device_mac_history
            FOR EACH ROW EXECUTE FUNCTION app.inherit_tenant_for_device_mac();
    END IF;
    -- pppoe_packages has no parent: new packages take the session tenant (from R2); until then
    -- they are created without one and show up in the M5 report.
    IF to_regclass('public.pppoe_packages') IS NOT NULL THEN
        DROP TRIGGER IF EXISTS trg_stamp_tenant ON public.pppoe_packages;
        CREATE TRIGGER trg_stamp_tenant BEFORE INSERT ON public.pppoe_packages
            FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();
    END IF;
END $$;

-- network_device -> network_routers by a real key instead of the IP join (blueprint 13.6).
-- Filled by M4 from the unique IP match; the composite foreign key comes with the constraints.
ALTER TABLE network_device ADD COLUMN IF NOT EXISTS router_id BIGINT;
CREATE INDEX IF NOT EXISTS idx_network_device_router_id ON network_device (router_id);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA app TO ibs_app;
    END IF;
END $$;
