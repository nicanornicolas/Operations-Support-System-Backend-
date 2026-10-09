-- A device's MAC history: one row per company (owner decision 2026-10-05, choice 5).
--
-- Until now there was one row per (phone, MAC) for the whole platform, filed under whichever
-- company saw the device last. A phone that buys from two companies had its history shown to,
-- and updated by, only one of them. Under row security each company sees only its own row,
-- so a second company's purchase would try to create "the" row again and collide.
--
-- After this migration:
--   * the unique key is (company, phone, MAC);
--   * a new row is filed under the company the purchase is made in (falling back to the
--     company that last saw the MAC only when the work has no company bound);
--   * a company that already saw a device, but had no row for it, gets one from its sessions.
-- No row is deleted or moved. Safe to run more than once.

-- 1. New rows take the company of the work that writes them.
CREATE OR REPLACE FUNCTION app.inherit_tenant_for_device_mac() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NULL THEN
        NEW.tenant_id := COALESCE(app.tenant_id(), app.tenant_for_mac(NEW.mac_address));
    END IF;
    RETURN NEW;
END $$;

-- 2. The key: one row per company, phone and MAC.
DO $$
DECLARE
    old record;
BEGIN
    FOR old IN
        SELECT c.conname
          FROM pg_constraint c
         WHERE c.conrelid = 'public.device_mac_history'::regclass AND c.contype = 'u'
           AND (SELECT array_agg(a.attname::text ORDER BY a.attname)
                  FROM unnest(c.conkey) k JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k)
               = ARRAY['mac_address', 'phone_number']
    LOOP
        EXECUTE format('ALTER TABLE public.device_mac_history DROP CONSTRAINT %I', old.conname);
    END LOOP;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_device_mac_history_tenant_phone_mac') THEN
        ALTER TABLE public.device_mac_history
            ADD CONSTRAINT uq_device_mac_history_tenant_phone_mac UNIQUE (tenant_id, phone_number, mac_address);
    END IF;
END $$;

-- 3. Companies that saw a device through their own sessions and have no row for it.
INSERT INTO device_mac_history (phone_number, mac_address, device_type, last_used_at, times_used, created_at, tenant_id)
SELECT s.client_phone, s.mac_address, 'WIFI', max(s.created_at), count(*), min(s.created_at), s.tenant_id
  FROM hotspot_session s
 WHERE s.client_phone IS NOT NULL AND s.mac_address IS NOT NULL AND s.tenant_id IS NOT NULL
   -- only devices that already have a history row somewhere (real devices, not voucher placeholders)
   AND EXISTS (SELECT 1 FROM device_mac_history h
                WHERE h.phone_number = s.client_phone AND h.mac_address = s.mac_address)
   AND NOT EXISTS (SELECT 1 FROM device_mac_history h
                    WHERE h.phone_number = s.client_phone AND h.mac_address = s.mac_address
                      AND h.tenant_id = s.tenant_id)
 GROUP BY s.client_phone, s.mac_address, s.tenant_id;
