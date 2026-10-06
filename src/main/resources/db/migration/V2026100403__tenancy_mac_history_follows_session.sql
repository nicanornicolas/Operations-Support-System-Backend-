-- =============================================================================
-- Found by the M6b watch (2026-10-04): device_mac_history rows without a company.
--
-- A MAC-history row takes its company from the hotspot sessions of the same MAC
-- (app.tenant_for_mac). That lookup answered only when ALL sessions of the MAC belonged to
-- one company, so a device that has used the hotspots of two companies got no company.
--
-- Fix 1: when a MAC has sessions in more than one company, the most recent session decides
--        (for a new history row that is the session just created in the same transaction).
-- Fix 2: when a hotspot session is created (or its MAC / company is set), history rows for
--        that MAC that still have no company take the session's company. Covers any writer
--        that records the MAC before its session.
-- Then fill what can be filled now and refresh the quarantine, so any remaining
-- company-less row is visible for a decision (scripts/db/r1_quarantine_review.sql).
--
-- Known limit, for R3: device_mac_history is unique on (phone_number, mac_address), so a
-- roaming device has ONE history row, owned by the company that saw it first.
-- Idempotent.
-- =============================================================================

CREATE OR REPLACE FUNCTION app.tenant_for_mac(p_mac text) RETURNS uuid
LANGUAGE plpgsql STABLE AS $$
DECLARE
    result uuid;
BEGIN
    SELECT hs.tenant_id
      INTO result
      FROM public.hotspot_session hs
     WHERE p_mac IS NOT NULL AND upper(hs.mac_address) = upper(p_mac) AND hs.tenant_id IS NOT NULL
     ORDER BY hs.id DESC
     LIMIT 1;
    RETURN result;
END $$;

CREATE OR REPLACE FUNCTION app.mac_history_follows_session() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NOT NULL AND NEW.mac_address IS NOT NULL THEN
        UPDATE public.device_mac_history h
           SET tenant_id = NEW.tenant_id
         WHERE h.tenant_id IS NULL
           AND upper(h.mac_address) = upper(NEW.mac_address);
    END IF;
    RETURN NULL;
END $$;

DROP TRIGGER IF EXISTS trg_mac_history_follows_session ON hotspot_session;
CREATE TRIGGER trg_mac_history_follows_session
    AFTER INSERT OR UPDATE OF mac_address, tenant_id ON hotspot_session
    FOR EACH ROW EXECUTE FUNCTION app.mac_history_follows_session();

-- Rows that can be placed now, and the quarantine refreshed for the ones that cannot.
SELECT count(*) AS tables_checked FROM app.backfill_tenants();

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA app TO ibs_app;
    END IF;
END $$;
