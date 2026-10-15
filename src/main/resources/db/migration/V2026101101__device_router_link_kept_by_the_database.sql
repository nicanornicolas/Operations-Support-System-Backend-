-- =============================================================================
-- A router is two records: network_device (hotspot sessions, payments, the routers list)
-- and network_routers (health readings, outages, the router's own page). The link between
-- them is network_device.router_id.
--
-- Found 2026-10-11 (BEDAK-NEWYORK): nothing in the application writes that link. It was
-- filled by one-off statements in V2026100401 and V2026100706, so every router registered
-- since then has no link: its page says "not linked to a NAS device", shows it offline with
-- no users and no revenue, and outages are not tied to its sessions, while the routers list
-- shows it online.
--
-- Fix: the database keeps the link, whichever screen or script writes the records. A device
-- is linked when exactly one router of the same company has its address; a second candidate
-- leaves it unlinked for a person to decide. An existing link is never changed.
-- Idempotent.
-- =============================================================================

CREATE OR REPLACE FUNCTION app.router_for_device(p_tenant uuid, p_ip text, p_vpn_ip text) RETURNS bigint
LANGUAGE sql STABLE AS $$
    SELECT CASE WHEN count(*) = 1 THEN min(r.idxno) END
      FROM public.network_routers r
     WHERE r.tenant_id = p_tenant
       AND (   NULLIF(split_part(btrim(coalesce(p_ip, '')), '/', 1), '')     IN (r.vpn_ip, r.ip_address)
            OR NULLIF(split_part(btrim(coalesce(p_vpn_ip, '')), '/', 1), '') IN (r.vpn_ip, r.ip_address));
$$;

-- the device is written after its router exists (manual onboarding) ...
CREATE OR REPLACE FUNCTION app.link_device_to_router() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.router_id IS NULL AND NEW.tenant_id IS NOT NULL AND COALESCE(NEW.active, true) THEN
        NEW.router_id := app.router_for_device(NEW.tenant_id, NEW.ip_address, NEW.vpn_ip);
    END IF;
    RETURN NEW;
END $$;

-- named to run after trg_sync_tenant, which fills tenant_id
DROP TRIGGER IF EXISTS trg_z_link_router ON network_device;
CREATE TRIGGER trg_z_link_router
    BEFORE INSERT OR UPDATE OF ip_address, vpn_ip, tenant_id, active ON network_device
    FOR EACH ROW EXECUTE FUNCTION app.link_device_to_router();

-- ... or the router is written after its device (zero-touch provisioning)
CREATE OR REPLACE FUNCTION app.link_router_to_devices() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NOT NULL THEN
        UPDATE public.network_device d
           SET router_id = NEW.idxno
         WHERE d.router_id IS NULL
           AND d.active
           AND d.tenant_id = NEW.tenant_id
           AND app.router_for_device(d.tenant_id, d.ip_address, d.vpn_ip) = NEW.idxno;
    END IF;
    RETURN NULL;
END $$;

DROP TRIGGER IF EXISTS trg_link_router_to_devices ON network_routers;
CREATE TRIGGER trg_link_router_to_devices
    AFTER INSERT OR UPDATE OF ip_address, vpn_ip, tenant_id ON network_routers
    FOR EACH ROW EXECUTE FUNCTION app.link_router_to_devices();

-- routers registered since the last one-off fill
UPDATE network_device d
   SET router_id = app.router_for_device(d.tenant_id, d.ip_address, d.vpn_ip)
 WHERE d.router_id IS NULL
   AND d.active
   AND app.router_for_device(d.tenant_id, d.ip_address, d.vpn_ip) IS NOT NULL;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA app TO ibs_app;
    END IF;
END $$;
