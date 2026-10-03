-- =============================================================================
-- R1 / owner decisions of 2026-09-29 on the M4 quarantine. Rule-based (no row ids), so it
-- applies to production's current data; idempotent; never deletes a row that something
-- still references (WARNING instead). Every closed quarantine row records the decision.
--
--  1. Device RTR-BDK-A: it carried Bedak's hotspot sessions, then was relabelled Adrinold by
--     an UPDATE (blueprint D-12 forbids that). Keep it as Adrinold's; give Bedak's history a
--     retired Bedak device record and point Bedak's sessions at it.
--  2. Accept the single suggestions: company alias 'bdk' -> Bedak; location MWAIMA -> the
--     company of its routers (Adrinold).
--  3. Hotspot payments with no company, dated before 2026-09-23, belong to Bedak: the only
--     paybill in use was Bedak's 4328053 (Adrinold's was added 2026-09-21 and Adrinold had no
--     router before 2026-09-24). Their ledger postings follow the payment.
--  4. Staff/customer accounts with no company are retired (inactive, cannot log in).
--     SYSADMINs mogada, Dan Komen and Benjamin Cheboi remain in apiuser.
--  5. Removed as test data: subscribers with no company; the customer and PPPoE account with
--     no company (and the PPPoE account's RADIUS rows); IP pools with no company and no router.
-- =============================================================================

DO $$
DECLARE
    bdk  uuid := app.company_id_for_code('CMP-BDK-001');
    adr  uuid := app.company_id_for_code('CMP-ADR-001');
    old_dev   network_device%ROWTYPE;
    retired_id bigint;
    cols text;
    who  text := 'owner decision 2026-09-29';
    q record;
    n int;
BEGIN
    IF bdk IS NULL OR adr IS NULL THEN
        RAISE EXCEPTION 'owner decisions: companies CMP-BDK-001 / CMP-ADR-001 not found';
    END IF;

    -- 1. RTR-BDK-A ---------------------------------------------------------------
    SELECT * INTO old_dev FROM network_device WHERE name = 'RTR-BDK-A' AND tenant_id = adr LIMIT 1;
    IF FOUND AND EXISTS (SELECT 1 FROM hotspot_session WHERE device_id = old_dev.id AND tenant_id = bdk) THEN
        SELECT id INTO retired_id FROM network_device WHERE name = 'RTR-BDK-A-RETIRED';
        IF retired_id IS NULL THEN
            -- copy every column except identity/unique/ownership ones, then set those explicitly
            SELECT string_agg(quote_ident(column_name), ', ' ORDER BY ordinal_position) INTO cols
              FROM information_schema.columns
             WHERE table_schema = 'public' AND table_name = 'network_device'
               AND column_name NOT IN ('id','name','ip_address','company_id','tenant_id','active','online',
                                       'winbox_tunnel_port','wireguard_public_key','router_id','vpn_ip');
            EXECUTE format('INSERT INTO network_device (%1$s, name, ip_address, company_id, active, online)
                            SELECT %1$s, %2$L, %3$L, %4$L, false, false FROM network_device WHERE id = $1
                            RETURNING id',
                           cols, 'RTR-BDK-A-RETIRED', old_dev.ip_address || ' (retired #' || old_dev.id || ')', 'CMP-BDK-001')
               INTO retired_id USING old_dev.id;
            RAISE NOTICE 'owner decisions: retired Bedak device record % created for device %', retired_id, old_dev.id;
        END IF;
        UPDATE hotspot_session SET device_id = retired_id WHERE device_id = old_dev.id AND tenant_id = bdk;
        GET DIAGNOSTICS n = ROW_COUNT;
        RAISE NOTICE 'owner decisions: % Bedak hotspot sessions moved to the retired Bedak device record', n;
        UPDATE _tenant_quarantine qq
           SET status = 'RESOLVED', resolved_tenant_id = bdk, resolved_by = who, resolved_at = now(),
               note = 'history kept on Bedak: sessions moved to retired device RTR-BDK-A-RETIRED'
          FROM hotspot_session hs
         WHERE qq.source_table = 'hotspot_session' AND qq.reason = 'PARENT_MISMATCH' AND qq.status = 'OPEN'
           AND hs.id::text = qq.source_pk AND hs.device_id = retired_id;
    END IF;

    -- 2. Single suggestions: company alias and MWAIMA --------------------------------
    FOR q IN SELECT id FROM _tenant_quarantine
              WHERE status = 'OPEN' AND array_length(candidate_tenant_ids, 1) = 1
                AND (reason = 'UNKNOWN_COMPANY'
                     OR (source_table = 'locations' AND note LIKE 'suggested from the routers%'))
    LOOP
        PERFORM app.resolve_quarantine(q.id, NULL, who, 'accepted suggestion');
    END LOOP;

    -- 3. Untracked hotspot payments -> Bedak; postings follow ---------------------------
    UPDATE trigger_payments SET tenant_id = bdk
     WHERE tenant_id IS NULL AND datecreated < '2026-09-23';
    UPDATE account_postings ap SET tenant_id = tp.tenant_id
      FROM trigger_payments tp
     WHERE ap.tenant_id IS NULL AND tp.tenant_id IS NOT NULL AND tp.id::text = ap.source_id::text;
    UPDATE _tenant_quarantine qq
       SET status = 'RESOLVED', resolved_tenant_id = bdk, resolved_by = who, resolved_at = now(),
           note = 'paid to Bedak paybill 4328053 (only paybill in use before 2026-09-23)'
      FROM trigger_payments tp
     WHERE qq.source_table = 'trigger_payments' AND qq.status = 'OPEN' AND qq.reason <> 'PARENT_MISMATCH'
       AND tp.id::text = qq.source_pk AND tp.tenant_id = bdk;
    UPDATE _tenant_quarantine qq
       SET status = 'RESOLVED', resolved_tenant_id = ap.tenant_id, resolved_by = who, resolved_at = now(),
           note = 'follows its hotspot payment'
      FROM account_postings ap
     WHERE qq.source_table = 'account_postings' AND qq.status = 'OPEN'
       AND ap.id::text = qq.source_pk AND ap.tenant_id IS NOT NULL;

    -- 4. Retire staff/customer accounts without a company --------------------------------
    UPDATE users SET isactive = false, can_login = false
     WHERE tenant_id IS NULL AND role <> 'INVESTOR' AND (isactive IS NOT FALSE OR can_login IS NOT FALSE);
    UPDATE _tenant_quarantine qq
       SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
           note = 'account retired (inactive, no login); SYSADMINs use apiuser'
      FROM users u
     WHERE qq.source_table = 'users' AND qq.status = 'OPEN' AND u.idxno::text = qq.source_pk
       AND u.tenant_id IS NULL AND u.isactive = false AND u.can_login = false;

    -- 5. Test data removal (skip anything still referenced) -------------------------------
    FOR q IN SELECT idxno FROM subscribers WHERE tenant_id IS NULL LOOP
        BEGIN
            DELETE FROM subscribers WHERE idxno = q.idxno;
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted: test subscriber'
             WHERE source_table = 'subscribers' AND source_pk = q.idxno::text AND status = 'OPEN';
        EXCEPTION WHEN foreign_key_violation THEN
            RAISE WARNING 'owner decisions: subscriber % still referenced, kept', q.idxno;
        END;
    END LOOP;

    FOR q IN SELECT id, username FROM pppoe_accounts WHERE tenant_id IS NULL LOOP
        BEGIN
            DELETE FROM pppoe_accounts WHERE id = q.id;
            DELETE FROM radcheck     WHERE username = q.username;
            DELETE FROM radreply     WHERE username = q.username;
            DELETE FROM radusergroup WHERE username = q.username;
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted: test PPPoE account (and its RADIUS rows)'
             WHERE source_table = 'pppoe_accounts' AND source_pk = q.id::text AND status = 'OPEN';
        EXCEPTION WHEN foreign_key_violation THEN
            RAISE WARNING 'owner decisions: PPPoE account % still referenced, kept', q.username;
        END;
    END LOOP;

    FOR q IN SELECT idxno FROM customers WHERE tenant_id IS NULL LOOP
        BEGIN
            DELETE FROM customers WHERE idxno = q.idxno;
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted: test customer'
             WHERE source_table = 'customers' AND source_pk = q.idxno::text AND status = 'OPEN';
        EXCEPTION WHEN foreign_key_violation THEN
            RAISE WARNING 'owner decisions: customer % still referenced, kept', q.idxno;
        END;
    END LOOP;

    FOR q IN SELECT pool_id FROM network_ip_pool WHERE tenant_id IS NULL AND network_device_id IS NULL LOOP
        BEGIN
            DELETE FROM network_ip_pool WHERE pool_id = q.pool_id;
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted: placeholder pool; pools are created per company router'
             WHERE source_table = 'network_ip_pool' AND source_pk = q.pool_id::text AND status = 'OPEN';
        EXCEPTION WHEN foreign_key_violation THEN
            RAISE WARNING 'owner decisions: IP pool % still referenced, kept', q.pool_id;
        END;
    END LOOP;
END $$;

-- Children (reconciliation entries, stations, ...) follow; quarantine refreshed.
SELECT * FROM app.backfill_tenants();
