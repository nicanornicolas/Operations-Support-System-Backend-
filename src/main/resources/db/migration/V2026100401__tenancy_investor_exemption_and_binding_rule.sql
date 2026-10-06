-- =============================================================================
-- Tenancy follow-up to the canonical role codes (V2026100301) and the RBAC binding rule.
-- New migration; no applied migration is edited.
--
--  1. app.backfill_tenants(): the users exemption was written as role <> 'INVESTOR'.
--     Investors are stored as '04' since V2026100301, so the next run would quarantine
--     every investor account. Redefined to exempt by role_key = 'INVESTOR', and to exempt
--     retired accounts (inactive and unable to log in) and soft-deleted ones: none of them
--     needs a company. Everything else in the function is unchanged.
--  2. chk_platform_role_no_company (D-RB4): retired / soft-deleted accounts are exempt, so
--     the rule can be validated. Re-activating such an account without a company is refused.
--     Validated only when existing rows satisfy it; otherwise left NOT VALID with a WARNING.
--  3. tenant_settings: every company gets a row, now and when a company is created.
-- Idempotent.
-- =============================================================================

-- 1 ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION app.backfill_tenants()
RETURNS TABLE (table_name text, total_rows bigint, without_tenant bigint)
LANGUAGE plpgsql AS $$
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
    parent_links text[][] := ARRAY[   -- in dependency order
        ['stations',                  'locations',           'idxno',               'location_idxno'],
        ['customer_devices',          'customers',           'idxno',               'customer_idxno'],
        ['pppoe_subscriptions',       'pppoe_accounts',      'id',                  'account_id'],
        ['pppoe_payments',            'pppoe_subscriptions', 'id',                  'subscription_id'],
        ['router_ownership_history',  'network_routers',     'idxno',               'router_id'],
        ['router_health_snapshots',   'network_routers',     'idxno',               'router_id'],
        ['revenue_share_rules',       'investor_agreements', 'id',                  'agreement_id'],
        ['ticket_comments',           'tickets',             'idxno',               'ticket_id'],
        ['pppoe_alert_configs',       'customers',           'customer_id',         'customer_id'],
        ['mpesa_reconciliation_entry','trigger_payments',    'checkout_request_id', 'checkout_request_id']];
    all_tables text[];
    t text;
    pk text;
    i int;
    n_total bigint;
    n_null bigint;
BEGIN
    -- 1. Rows with a known company code / company uuid
    FOREACH t IN ARRAY code_tables LOOP
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        EXECUTE format('UPDATE public.%I SET tenant_id = app.company_id_for_code(company_id)
                        WHERE tenant_id IS NULL AND app.company_id_for_code(company_id) IS NOT NULL', t);
    END LOOP;
    FOREACH t IN ARRAY uuid_tables LOOP
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        EXECUTE format('UPDATE public.%I SET tenant_id = company_id
                        WHERE tenant_id IS NULL AND company_id IS NOT NULL', t);
    END LOOP;

    -- 2. network_device.router_id from the unique IP match
    UPDATE network_device d SET router_id = r.idxno
    FROM network_routers r
    WHERE d.router_id IS NULL AND r.ip_address = d.ip_address
      AND (SELECT count(*) FROM network_routers r2 WHERE r2.ip_address = d.ip_address) = 1;

    -- 3. Children inherit from parents
    FOR i IN 1 .. array_length(parent_links, 1) LOOP
        CONTINUE WHEN to_regclass('public.' || parent_links[i][1]) IS NULL;
        EXECUTE format('UPDATE public.%1$I c SET tenant_id = p.tenant_id FROM public.%2$I p
                        WHERE c.tenant_id IS NULL AND p.tenant_id IS NOT NULL AND p.%3$I::text = c.%4$I::text',
                       parent_links[i][1], parent_links[i][2], parent_links[i][3], parent_links[i][4]);
    END LOOP;
    IF to_regclass('public.device_mac_history') IS NOT NULL THEN
        UPDATE device_mac_history SET tenant_id = app.tenant_for_mac(mac_address)
        WHERE tenant_id IS NULL AND app.tenant_for_mac(mac_address) IS NOT NULL;
    END IF;

    -- 4. Close quarantine rows whose source row now has a tenant (re-runs)
    all_tables := code_tables || uuid_tables || ARRAY['device_mac_history','pppoe_packages'];
    FOR i IN 1 .. array_length(parent_links, 1) LOOP
        all_tables := all_tables || parent_links[i][1];
    END LOOP;
    FOREACH t IN ARRAY all_tables LOOP
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        pk := app.pk_column(t);
        CONTINUE WHEN pk IS NULL;
        EXECUTE format('UPDATE _tenant_quarantine q SET status = %L, resolved_tenant_id = s.tenant_id,
                               resolved_by = COALESCE(q.resolved_by, %L), resolved_at = now()
                        FROM public.%I s
                        WHERE q.source_table = %L AND q.status = %L AND q.reason <> %L
                          AND s.%I::text = q.source_pk AND s.tenant_id IS NOT NULL',
                       'RESOLVED', 'backfill', t, t, 'OPEN', 'PARENT_MISMATCH', pk);
    END LOOP;

    -- 5. Quarantine rows still without a tenant
    FOREACH t IN ARRAY all_tables LOOP
        CONTINUE WHEN to_regclass('public.' || t) IS NULL OR t = 'audit_log';   -- audit_log: R2
        pk := app.pk_column(t);
        IF pk IS NULL THEN
            RAISE WARNING 'backfill: % has no single-column primary key; not quarantined', t;
            CONTINUE;
        END IF;
        IF t = ANY (code_tables) THEN
            EXECUTE format($q$
                INSERT INTO _tenant_quarantine (source_table, source_pk, reason, legacy_company_id, candidate_tenant_ids)
                SELECT %1$L, s.%2$I::text,
                       CASE WHEN s.company_id IS NULL OR btrim(s.company_id) = '' THEN 'NO_COMPANY' ELSE 'UNKNOWN_COMPANY' END,
                       s.company_id,
                       (SELECT array_agg(c.id) FROM companies c
                         WHERE s.company_id IS NOT NULL AND lower(btrim(c.alias)) = lower(btrim(s.company_id)))
                FROM public.%1$I s
                WHERE s.tenant_id IS NULL %3$s
                ON CONFLICT (source_table, source_pk) DO NOTHING$q$,
                t, pk, CASE WHEN t = 'users' THEN $c$AND s.role_key IS DISTINCT FROM 'INVESTOR' AND s.deleted_at IS NULL
                                                     AND (s.isactive IS NOT FALSE OR s.can_login IS NOT FALSE)$c$ ELSE '' END);
        ELSE
            EXECUTE format($q$
                INSERT INTO _tenant_quarantine (source_table, source_pk, reason)
                SELECT %1$L, s.%2$I::text, %3$L
                FROM public.%1$I s WHERE s.tenant_id IS NULL
                ON CONFLICT (source_table, source_pk) DO NOTHING$q$,
                t, pk, CASE WHEN t = ANY (uuid_tables) THEN 'NO_COMPANY'
                            WHEN t = 'pppoe_packages'   THEN 'NO_COMPANY'
                            ELSE 'NO_PARENT' END);
        END IF;
    END LOOP;

    -- 6. Suggestion for locations: the single company of the routers at its stations
    UPDATE _tenant_quarantine q
       SET candidate_tenant_ids = sub.cands,
           note = COALESCE(q.note, 'suggested from the routers at this location')
      FROM (SELECT l.idxno::text AS pk, array_agg(DISTINCT r.tenant_id) AS cands
              FROM locations l
              JOIN stations s ON s.location_idxno = l.idxno
              JOIN network_routers r ON r.station_idxno = s.idxno AND r.tenant_id IS NOT NULL
             WHERE l.tenant_id IS NULL
             GROUP BY l.idxno) sub
     WHERE q.source_table = 'locations' AND q.source_pk = sub.pk AND q.status = 'OPEN'
       AND q.candidate_tenant_ids IS NULL;

    -- 7. Parent/child disagreements (both sides have a tenant) — recorded, never changed.
    --    Both companies are listed, so no mismatch can be accepted without an explicit choice:
    --    often the history is right and the parent was re-assigned by an UPDATE (blueprint D-12).
    INSERT INTO _tenant_quarantine (source_table, source_pk, reason, candidate_tenant_ids, note)
    SELECT 'network_routers', r.idxno::text, 'PARENT_MISMATCH', ARRAY[r.tenant_id, l.tenant_id],
           'router company differs from its station''s location company'
    FROM network_routers r
    JOIN stations s ON s.idxno = r.station_idxno
    JOIN locations l ON l.idxno = s.location_idxno
    WHERE r.tenant_id IS NOT NULL AND l.tenant_id IS NOT NULL AND r.tenant_id <> l.tenant_id
    ON CONFLICT (source_table, source_pk) DO NOTHING;

    INSERT INTO _tenant_quarantine (source_table, source_pk, reason, candidate_tenant_ids, note)
    SELECT 'network_device', d.id::text, 'PARENT_MISMATCH', ARRAY[d.tenant_id, r.tenant_id],
           'device company differs from the router with the same IP'
    FROM network_device d JOIN network_routers r ON r.idxno = d.router_id
    WHERE d.tenant_id IS NOT NULL AND r.tenant_id IS NOT NULL AND d.tenant_id <> r.tenant_id
    ON CONFLICT (source_table, source_pk) DO NOTHING;

    INSERT INTO _tenant_quarantine (source_table, source_pk, reason, candidate_tenant_ids, note)
    SELECT 'hotspot_session', hs.id::text, 'PARENT_MISMATCH', ARRAY[hs.tenant_id, d.tenant_id],
           'session company differs from its device'
    FROM hotspot_session hs JOIN network_device d ON d.id = hs.device_id
    WHERE hs.tenant_id IS NOT NULL AND d.tenant_id IS NOT NULL AND hs.tenant_id <> d.tenant_id
    ON CONFLICT (source_table, source_pk) DO NOTHING;

    INSERT INTO _tenant_quarantine (source_table, source_pk, reason, candidate_tenant_ids, note)
    SELECT 'trigger_payments', tp.id::text, 'PARENT_MISMATCH', ARRAY[tp.tenant_id, hs.tenant_id],
           'payment company differs from its hotspot session'
    FROM trigger_payments tp JOIN hotspot_session hs ON hs.id = tp.session_id
    WHERE tp.tenant_id IS NOT NULL AND hs.tenant_id IS NOT NULL AND tp.tenant_id <> hs.tenant_id
    ON CONFLICT (source_table, source_pk) DO NOTHING;

    -- 8. Report
    FOREACH t IN ARRAY all_tables LOOP
        CONTINUE WHEN to_regclass('public.' || t) IS NULL;
        EXECUTE format('SELECT count(*), count(*) FILTER (WHERE tenant_id IS NULL) FROM public.%I', t)
           INTO n_total, n_null;
        table_name := t; total_rows := n_total; without_tenant := n_null;
        RETURN NEXT;
    END LOOP;
END $$;

-- 2 ---------------------------------------------------------------------------
ALTER TABLE users DROP CONSTRAINT IF EXISTS chk_platform_role_no_company;
ALTER TABLE users ADD CONSTRAINT chk_platform_role_no_company
    CHECK (
        role_key IS NULL
        OR role_key = 'INVESTOR'
        OR deleted_at IS NOT NULL
        OR (isactive IS FALSE AND can_login IS FALSE)
        OR (role_key = 'SYSADMIN') = (company_id IS NULL)
    ) NOT VALID;

DO $$
DECLARE
    violating int;
BEGIN
    SELECT count(*) INTO violating
      FROM users u
     WHERE u.role_key IS NOT NULL
       AND u.role_key <> 'INVESTOR'
       AND u.deleted_at IS NULL
       AND NOT (u.isactive IS FALSE AND u.can_login IS FALSE)
       AND ((u.role_key = 'SYSADMIN') <> (u.company_id IS NULL));
    IF violating = 0 THEN
        ALTER TABLE users VALIDATE CONSTRAINT chk_platform_role_no_company;
        RAISE NOTICE 'binding rule chk_platform_role_no_company validated';
    ELSE
        RAISE WARNING 'chk_platform_role_no_company left NOT VALID: % active account(s) break the binding rule', violating;
    END IF;
END $$;

-- 3 ---------------------------------------------------------------------------
INSERT INTO tenant_settings (tenant_id, status)
SELECT c.id, CASE WHEN c.is_active THEN 'ACTIVE' ELSE 'SUSPENDED' END
  FROM companies c
ON CONFLICT (tenant_id) DO NOTHING;

CREATE OR REPLACE FUNCTION app.company_default_settings() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO tenant_settings (tenant_id, status)
    VALUES (NEW.id, CASE WHEN NEW.is_active THEN 'ACTIVE' ELSE 'ONBOARDING' END)
    ON CONFLICT (tenant_id) DO NOTHING;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_companies_default_settings ON companies;
CREATE TRIGGER trg_companies_default_settings AFTER INSERT ON companies
    FOR EACH ROW EXECUTE FUNCTION app.company_default_settings();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA app TO ibs_app;
    END IF;
END $$;
