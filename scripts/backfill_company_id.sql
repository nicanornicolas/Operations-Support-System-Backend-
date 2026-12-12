-- R-06 backfill: stamp company_id (and station_id where resolvable) onto rows
-- of the high-risk scoped tables created before tenant columns existed.
-- Run once manually (or via a deploy hook) AFTER V2026091304. Every statement
-- is guarded so the script is safe on any deployment.

DO $$
DECLARE
    company_resolved BOOLEAN;
BEGIN
    -- hotspot_billings: backfill from hotspot_session via phone/device when possible.
    IF to_regclass('public.hotspot_billings') IS NOT NULL
       AND to_regclass('public.hotspot_session') IS NOT NULL THEN
        EXECUTE '
            UPDATE public.hotspot_billings hb
            SET company_id = COALESCE(
                (SELECT hs.company_id FROM public.hotspot_session hs
                  WHERE hs.phone = hb.phone_number AND hs.company_id IS NOT NULL LIMIT 1),
                (SELECT hs.company_id FROM public.hotspot_session hs
                  WHERE hs.mac_address = hb.mac_address AND hs.company_id IS NOT NULL LIMIT 1)
            )
            WHERE hb.company_id IS NULL';
    END IF;

    -- audit_log: leave NULL (unresolvable). Future rows are stamped by
    -- AuditLogService from the JWT principal at write time.
END $$;

-- Verify: any rows left with a NULL company_id are expected to be pre-tenant
-- history; new writes are always stamped by the application layer. Each table
-- is checked only when it exists so the script runs on any deployment.
DO $$
DECLARE
    tbl TEXT;
    cnt BIGINT;
BEGIN
    FOREACH tbl IN ARRAY ARRAY['hotspot_billings', 'billing_invoices', 'radius_payment_events', 'audit_log'] LOOP
        IF to_regclass(('public.' || tbl)::text) IS NOT NULL THEN
            EXECUTE format('SELECT count(*) FROM public.%I WHERE company_id IS NULL', tbl) INTO cnt;
            RAISE NOTICE 'backfill check: % null company_id rows in %', cnt, tbl;
        ELSE
            RAISE NOTICE 'backfill check: skipping % (table absent)', tbl;
        END IF;
    END LOOP;
END $$;