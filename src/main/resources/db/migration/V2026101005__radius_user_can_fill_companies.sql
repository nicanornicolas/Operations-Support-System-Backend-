-- Wave 7, stage 7.1 (database part): FreeRADIUS can run as ibs_radius instead of postgres.
--
-- ibs_radius already reads login entries and routers and writes accounting and login
-- results (r0 roles / D3 grants). Two things were missing:
--   1. The company fill on FreeRADIUS's own rows (V2026101004) looks the router or session
--      up in network_device, hotspot_session and pppoe_accounts. Those tables are under row
--      security and ibs_radius has no policy on them, so the lookups would find nothing.
--      They now run with the rights of the migration user (which bypasses row security):
--      fixed read-only queries returning one company id, with a fixed search path.
--   2. Its sequences and the helper functions the triggers call.
-- Changes nothing while FreeRADIUS still logs in as postgres. Safe to run more than once.

ALTER FUNCTION app.tenant_for_router_address(text) SECURITY DEFINER SET search_path = public, app, pg_temp;
ALTER FUNCTION app.tenant_for_radius_username(text) SECURITY DEFINER SET search_path = public, app, pg_temp;

DO $$
DECLARE
    s record;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_radius') THEN
        RAISE NOTICE 'RADIUS_USER role ibs_radius does not exist: nothing granted';
        RETURN;
    END IF;
    -- the lookups must belong to a user that bypasses row security
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_migrator' AND rolbypassrls) THEN
        ALTER FUNCTION app.tenant_for_router_address(text) OWNER TO ibs_migrator;
        ALTER FUNCTION app.tenant_for_radius_username(text) OWNER TO ibs_migrator;
    END IF;
    GRANT USAGE ON SCHEMA app TO ibs_radius;
    GRANT EXECUTE ON FUNCTION app.tenant_id(), app.tenant_for_router_address(text),
        app.tenant_for_radius_username(text) TO ibs_radius;
    GRANT SELECT, INSERT, UPDATE ON radacct TO ibs_radius;
    GRANT SELECT, INSERT ON radpostauth TO ibs_radius;
    GRANT SELECT ON radcheck, radreply, radgroupcheck, radgroupreply, radusergroup, nas TO ibs_radius;
    FOR s IN
        SELECT pg_get_serial_sequence('public.' || t, c) AS seq
          FROM (VALUES ('radacct', 'radacctid'), ('radpostauth', 'id')) v(t, c)
    LOOP
        IF s.seq IS NOT NULL THEN
            EXECUTE format('GRANT USAGE, SELECT ON SEQUENCE %s TO ibs_radius', s.seq);
        END IF;
    END LOOP;
END $$;
