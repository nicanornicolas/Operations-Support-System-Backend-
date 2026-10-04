-- =============================================================================
-- R1 / M6a — company-aware foreign keys (blueprint 4.4, D-03, P-03 layer 1).
-- A child row can only point at a parent of the SAME company: (tenant_id, fk) references
-- (tenant_id, key). This makes the cross-company link behind the payment incident
-- (a Bedak session on an Adrinold device) impossible at the database level.
--
-- Safe for today's application:
--   * rows whose tenant_id is still NULL are not checked (MATCH SIMPLE), so nothing that
--     works today starts failing because of a missing company (NOT NULL comes in M6b);
--   * each new key copies the delete behaviour of the existing single-column key
--     (CASCADE / RESTRICT / SET NULL on the reference column only, tenant_id is kept);
--   * a key is VALIDATEd only when existing rows already satisfy it; otherwise it stays
--     NOT VALID (still enforced for every new or changed row) and a WARNING is logged,
--     so startup never fails on old data.
-- Not made company-aware on purpose:
--   * references to the person who acted (ticket creator / assigned agent / comment author,
--     expense creator, asset holder): staff, not ownership; some are retired accounts;
--   * references to pppoe_packages: packages get their company in R2 (package screen).
-- Idempotent.
-- =============================================================================

DO $$
DECLARE
    -- child, child column, parent, parent key, ON DELETE action
    links text[][] := ARRAY[
        ['stations',                 'location_idxno',              'locations',           'idxno', 'RESTRICT'],
        ['network_routers',          'station_idxno',               'stations',            'idxno', 'SET NULL'],
        ['network_routers',          'parent_mikrotik_id',          'network_device',      'id',    'SET NULL'],
        ['network_device',           'router_id',                   'network_routers',     'idxno', 'SET NULL'],
        ['hotspot_session',          'device_id',                   'network_device',      'id',    'NO ACTION'],
        ['trigger_payments',         'session_id',                  'hotspot_session',     'id',    'SET NULL'],
        ['customer_devices',         'customer_idxno',              'users',               'idxno', 'NO ACTION'],
        ['customer_devices',         'package_id',                  'net_packages',        'idxno', 'SET NULL'],
        ['tickets',                  'customer_id',                 'users',               'idxno', 'NO ACTION'],
        ['tickets',                  'creator_customer_id',         'users',               'idxno', 'NO ACTION'],
        ['tickets',                  'router_id',                   'network_routers',     'idxno', 'NO ACTION'],
        ['tickets',                  'pppoe_account_id',            'pppoe_accounts',      'id',    'NO ACTION'],
        ['ticket_comments',          'ticket_id',                   'tickets',             'idxno', 'CASCADE'],
        ['ticket_comments',          'author_customer_id',          'users',               'idxno', 'NO ACTION'],
        ['asset_item',               'linked_customer_device_id',   'customer_devices',    'idxno', 'NO ACTION'],
        ['asset_item',               'linked_network_device_id',    'network_device',      'id',    'NO ACTION'],
        ['asset_item',               'linked_network_router_idxno', 'network_routers',     'idxno', 'NO ACTION'],
        ['network_ip_pool',          'network_device_id',           'network_device',      'id',    'NO ACTION'],
        ['service_credits',          'outage_id',                   'network_outages',     'id',    'NO ACTION'],
        ['router_health_snapshots',  'router_id',                   'network_routers',     'idxno', 'CASCADE'],
        ['router_ownership_history', 'router_id',                   'network_routers',     'idxno', 'NO ACTION'],
        ['revenue_share_rules',      'agreement_id',                'investor_agreements', 'id',    'NO ACTION'],
        ['payment_intents',          'payment_account_id',          'payment_accounts',    'id',    'NO ACTION'],
        ['payment_intents',          'service_order_id',            'service_orders',      'id',    'CASCADE'],
        ['service_entitlements',     'service_order_id',            'service_orders',      'id',    'NO ACTION'],
        ['pppoe_subscriptions',      'account_id',                  'pppoe_accounts',      'id',    'SET NULL'],
        ['pppoe_payments',           'subscription_id',             'pppoe_subscriptions', 'id',    'NO ACTION'],
        ['customer_notes',           'customer_idxno',              'users',               'idxno', 'SET NULL'],
        ['sms_messages',             'customer_idxno',              'users',               'idxno', 'SET NULL']];
    i int;
    child text; ccol text; parent text; pkey text; act text;
    uq text; fk text; bad bigint; on_delete text;
BEGIN
    FOR i IN 1 .. array_length(links, 1) LOOP
        child := links[i][1]; ccol := links[i][2]; parent := links[i][3]; pkey := links[i][4]; act := links[i][5];
        CONTINUE WHEN to_regclass('public.' || child) IS NULL OR to_regclass('public.' || parent) IS NULL;
        CONTINUE WHEN NOT EXISTS (SELECT 1 FROM information_schema.columns
                                   WHERE table_schema = 'public' AND table_name = child AND column_name = ccol);

        -- parent side: (tenant_id, key) must be unique to be referenced
        uq := left('uq_' || parent || '_tenant_' || pkey, 63);
        IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = uq) THEN
            EXECUTE format('ALTER TABLE public.%I ADD CONSTRAINT %I UNIQUE (tenant_id, %I)', parent, uq, pkey);
        END IF;

        fk := left('fk_' || child || '_' || ccol || '_tenant', 63);
        IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = fk) THEN
            on_delete := CASE act WHEN 'SET NULL' THEN format('SET NULL (%I)', ccol) ELSE act END;
            EXECUTE format('ALTER TABLE public.%I ADD CONSTRAINT %I FOREIGN KEY (tenant_id, %I)
                            REFERENCES public.%I (tenant_id, %I) ON DELETE %s NOT VALID',
                           child, fk, ccol, parent, pkey, on_delete);
        END IF;

        IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = fk AND NOT convalidated) THEN
            EXECUTE format('SELECT count(*) FROM public.%1$I c
                            WHERE c.tenant_id IS NOT NULL AND c.%2$I IS NOT NULL
                              AND NOT EXISTS (SELECT 1 FROM public.%3$I p
                                              WHERE p.tenant_id = c.tenant_id AND p.%4$I = c.%2$I)',
                           child, ccol, parent, pkey) INTO bad;
            IF bad = 0 THEN
                EXECUTE format('ALTER TABLE public.%I VALIDATE CONSTRAINT %I', child, fk);
            ELSE
                RAISE WARNING 'M6a: % has % existing row(s) whose % points at another company''s %; % left NOT VALID (enforced for new rows)',
                              child, bad, ccol, parent, fk;
            END IF;
        END IF;
    END LOOP;
END $$;
