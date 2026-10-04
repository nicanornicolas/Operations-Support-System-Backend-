-- =============================================================================
-- R1 / owner decisions of 2026-09-29, part 2 — remove the remaining test data that has no
-- company (rule-based, idempotent; anything still referenced is kept with a WARNING):
--   * PPPoE payments with no company (unpaid STK pushes, June-July 2026, no receipts)
--   * tickets with no company (their comments are removed with them: ON DELETE CASCADE)
--   * routers named UNREGISTERED with no company (network discovery leftovers)
--   * device MAC history rows never seen in any hotspot session
--   * locations with no company, and their stations, when no router is attached to them
-- =============================================================================

DO $$
DECLARE
    who text := 'owner decision 2026-09-29';
    r record;
BEGIN
    FOR r IN SELECT id FROM pppoe_payments WHERE tenant_id IS NULL LOOP
        BEGIN
            DELETE FROM pppoe_payments WHERE id = r.id;
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted: unpaid test STK push'
             WHERE source_table = 'pppoe_payments' AND source_pk = r.id::text AND status = 'OPEN';
        EXCEPTION WHEN foreign_key_violation THEN
            RAISE WARNING 'owner decisions: PPPoE payment % still referenced, kept', r.id;
        END;
    END LOOP;

    FOR r IN SELECT idxno FROM tickets WHERE tenant_id IS NULL LOOP
        BEGIN
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted with its test ticket'
             WHERE source_table = 'ticket_comments' AND status = 'OPEN'
               AND source_pk IN (SELECT idxno::text FROM ticket_comments WHERE ticket_id = r.idxno);
            DELETE FROM tickets WHERE idxno = r.idxno;
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted: test ticket'
             WHERE source_table = 'tickets' AND source_pk = r.idxno::text AND status = 'OPEN';
        EXCEPTION WHEN foreign_key_violation THEN
            RAISE WARNING 'owner decisions: ticket % still referenced, kept', r.idxno;
        END;
    END LOOP;

    FOR r IN SELECT idxno FROM network_routers WHERE tenant_id IS NULL AND name = 'UNREGISTERED' LOOP
        BEGIN
            DELETE FROM network_routers WHERE idxno = r.idxno;
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted: unregistered discovery entry'
             WHERE source_table = 'network_routers' AND source_pk = r.idxno::text AND status = 'OPEN';
        EXCEPTION WHEN foreign_key_violation THEN
            RAISE WARNING 'owner decisions: router % still referenced, kept', r.idxno;
        END;
    END LOOP;

    FOR r IN SELECT id FROM device_mac_history WHERE tenant_id IS NULL LOOP
        DELETE FROM device_mac_history WHERE id = r.id;
        UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
               note = 'deleted: MAC never seen in a hotspot session'
         WHERE source_table = 'device_mac_history' AND source_pk = r.id::text AND status = 'OPEN';
    END LOOP;

    FOR r IN SELECT idxno, name FROM locations WHERE tenant_id IS NULL LOOP
        -- stations -> routers is ON DELETE SET NULL: never detach routers silently
        IF EXISTS (SELECT 1 FROM network_routers nr JOIN stations st ON st.idxno = nr.station_idxno
                    WHERE st.location_idxno = r.idxno) THEN
            RAISE WARNING 'owner decisions: location % (%) has routers, kept', r.idxno, r.name;
            CONTINUE;
        END IF;
        BEGIN
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted with unused location ' || r.name
             WHERE source_table = 'stations' AND status = 'OPEN'
               AND source_pk IN (SELECT idxno::text FROM stations WHERE location_idxno = r.idxno);
            DELETE FROM stations WHERE location_idxno = r.idxno;
            DELETE FROM locations WHERE idxno = r.idxno;
            UPDATE _tenant_quarantine SET status = 'WONT_FIX', resolved_by = who, resolved_at = now(),
                   note = 'deleted: unused location ' || r.name
             WHERE source_table = 'locations' AND source_pk = r.idxno::text AND status = 'OPEN';
        EXCEPTION WHEN foreign_key_violation THEN
            RAISE WARNING 'owner decisions: location % (%) still in use, kept', r.idxno, r.name;
        END;
    END LOOP;
END $$;

SELECT * FROM app.backfill_tenants();
