-- =============================================================================
-- R1 / M4 — fill tenant_id for existing rows; quarantine what cannot be placed
-- (blueprint 4.5, 13.5, 13.6, 13.7). Nothing is guessed: rows that cannot be placed
-- with certainty stay NULL and get an OPEN quarantine row, sometimes with a SUGGESTED
-- company (candidate_tenant_ids) that a person confirms.
--
-- Production data is small (largest table ~20k rows), so the backfill runs in this
-- migration instead of a batched ops procedure. It is a function, re-run after people
-- resolve quarantine rows:
--     SELECT * FROM app.backfill_tenants();                         -- fill + refresh quarantine
--     SELECT app.resolve_quarantine(<id>, NULL, '<who>', '<why>');  -- accept the single suggestion
--     SELECT app.resolve_quarantine(<id>, '<company uuid>', '<who>', '<why>');
-- Idempotent.
-- =============================================================================

-- Single-column primary key of a table (quarantine rows point at rows by it).
CREATE OR REPLACE FUNCTION app.pk_column(p_table text) RETURNS text
LANGUAGE sql STABLE AS $$
    SELECT a.attname::text
    FROM pg_index i
    JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[0]
    WHERE i.indrelid = ('public.' || quote_ident(p_table))::regclass
      AND i.indisprimary AND i.indnkeyatts = 1
$$;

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
                t, pk, CASE WHEN t = 'users' THEN $c$AND s.role <> 'INVESTOR'$c$ ELSE '' END);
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

-- A person's decision for one quarantine row. p_tenant NULL = accept the single suggestion.
-- For PARENT_MISMATCH rows the source row is moved to the chosen company.
CREATE OR REPLACE FUNCTION app.resolve_quarantine(p_id bigint, p_tenant uuid, p_by text, p_note text)
RETURNS text
LANGUAGE plpgsql AS $$
DECLARE
    q _tenant_quarantine%ROWTYPE;
    chosen uuid;
    pk text;
BEGIN
    SELECT * INTO q FROM _tenant_quarantine WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'quarantine row % not found', p_id; END IF;
    IF q.status <> 'OPEN' THEN RAISE EXCEPTION 'quarantine row % is already %', p_id, q.status; END IF;
    IF p_by IS NULL OR btrim(p_by) = '' THEN RAISE EXCEPTION 'say who decided (p_by)'; END IF;

    chosen := p_tenant;
    IF chosen IS NULL THEN
        IF q.candidate_tenant_ids IS NULL OR array_length(q.candidate_tenant_ids, 1) <> 1 THEN
            RAISE EXCEPTION 'row % has no single suggested company; pass the company id', p_id;
        END IF;
        chosen := q.candidate_tenant_ids[1];
    END IF;
    IF NOT EXISTS (SELECT 1 FROM companies WHERE id = chosen) THEN
        RAISE EXCEPTION 'company % does not exist', chosen;
    END IF;

    pk := app.pk_column(q.source_table);
    EXECUTE format('UPDATE public.%I SET tenant_id = $1 WHERE %I::text = $2', q.source_table, pk)
       USING chosen, q.source_pk;

    UPDATE _tenant_quarantine
       SET status = 'RESOLVED', resolved_tenant_id = chosen, resolved_by = p_by,
           resolved_at = now(), note = COALESCE(p_note, note)
     WHERE id = p_id;

    PERFORM app.backfill_tenants();          -- children of the resolved row inherit now
    RETURN format('%s %s -> %s', q.source_table, q.source_pk, app.company_code_for_id(chosen));
END $$;

-- First run
SELECT * FROM app.backfill_tenants();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA app TO ibs_app;
    END IF;
END $$;
