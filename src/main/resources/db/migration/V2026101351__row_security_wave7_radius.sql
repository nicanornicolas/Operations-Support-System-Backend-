-- Row security, wave 7 (stage 7.3): the RADIUS tables. After it every table with a company
-- column is secured, the RADIUS ones included.
--
-- Shape: company optional. A row with a company is seen and changed by that company and
-- read in platform scope; a row without one is platform-only; no company bound sees nothing.
--
-- Deployed first (V2026101201, live since 2026-10-12): a username's login entries move to
-- the company that rewrites them, session retention works per company, and a write shadow
-- recorded every application write these rules would refuse or skip.
--
-- Rehearsed 2026-10-12 on the production copy: FreeRADIUS's own database user reads every
-- login entry and writes accounting and login results; a company sees none of another's
-- entries or sessions; one device activating a voucher of each of two companies; retention
-- and accounting ingest; 20 screens for 5 callers compared with row security on and off.
--
-- The way back for one table, no deploy needed:
--   CALL app.unsecure_tenant_table('radacct');
CALL app.secure_optional_tenant_table('radcheck');
CALL app.secure_optional_tenant_table('radreply');
CALL app.secure_optional_tenant_table('radusergroup');
CALL app.secure_optional_tenant_table('radacct');
CALL app.secure_optional_tenant_table('radpostauth');
CALL app.secure_optional_tenant_table('nas');
-- FreeRADIUS (ibs_radius) is not a company: it answers every router. It keeps every row;
-- what it may do with them is still limited by its table grants (V2026101005): read login
-- entries and routers, write accounting and login results. Which entries a router's login
-- may use is decided in FreeRADIUS's own queries (stage 7.2), not here.
DO $$
DECLARE
    t text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_radius') THEN
        RAISE NOTICE 'ROW_SECURITY wave 7: role ibs_radius does not exist, no policy made for it';
        RETURN;
    END IF;
    FOREACH t IN ARRAY ARRAY['radcheck', 'radreply', 'radusergroup', 'radacct', 'radpostauth', 'nas'] LOOP
        EXECUTE format('DROP POLICY IF EXISTS radius_server_all ON public.%I', t);
        EXECUTE format('CREATE POLICY radius_server_all ON public.%I FOR ALL TO ibs_radius USING (true) WITH CHECK (true)', t);
    END LOOP;
END $$;

-- An investor's login reads the sessions of the routers it may see (router screens count
-- users and traffic from accounting rows). network_device already limits which routers.
CALL app.allow_investor_read_where('radacct',
    'EXISTS (SELECT 1 FROM public.network_device nd
              WHERE split_part(radacct.nasipaddress::text, ''/'', 1)
                    IN (nd.ip_address, split_part(coalesce(nd.vpn_ip, ''''), ''/'', 1)))');

-- The write shadow has done its work.
DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['radcheck', 'radreply', 'radusergroup', 'radacct', 'radpostauth'] LOOP
        EXECUTE format('DROP TRIGGER IF EXISTS trg_radius_write_shadow ON public.%I', t);
    END LOOP;
END $$;
DROP FUNCTION IF EXISTS app.radius_write_shadow();
DROP TABLE IF EXISTS app.radius_write_shadow;
