-- Wave 7, stage 7.0: the RADIUS tables learn which company each row belongs to.
--
-- No behaviour changes: FreeRADIUS's queries name their columns, so an extra column is
-- invisible to it, and nothing reads the new column yet. Optional by design: old login
-- entries that cannot be traced to any session or PPPoE account stay without a company
-- (production 2026-10-10: 20 of 2,154 usernames).
--
-- How a row's company is found:
--   login entries (radcheck, radreply, radusergroup)  the company the application works
--        under when it writes them; else the PPPoE account or hotspot session of the username
--   accounting (radacct)                                the router that sent it (its address)
--   login results (radpostauth)                         the company of the username's login entry
--   routers (nas)                                       the router with that address
-- Rows written by FreeRADIUS itself carry no company binding and are filled the same way.
-- A failed lookup never stops a RADIUS write: the row is then stored without a company.

CREATE OR REPLACE FUNCTION app.tenant_for_router_address(p_address text) RETURNS uuid
LANGUAGE sql STABLE AS $$
    SELECT d.tenant_id
      FROM public.network_device d
     WHERE p_address IS NOT NULL
       AND split_part(p_address, '/', 1) IN (d.ip_address, split_part(coalesce(d.vpn_ip, ''), '/', 1))
       AND d.tenant_id IS NOT NULL
     ORDER BY d.active DESC NULLS LAST
     LIMIT 1
$$;

CREATE OR REPLACE FUNCTION app.tenant_for_radius_username(p_username text) RETURNS uuid
LANGUAGE plpgsql STABLE AS $$
DECLARE
    found uuid;
    mac   text;
BEGIN
    IF p_username IS NULL OR p_username = '' THEN
        RETURN NULL;
    END IF;
    SELECT tenant_id INTO found FROM public.pppoe_accounts WHERE username = p_username AND tenant_id IS NOT NULL LIMIT 1;
    IF found IS NOT NULL THEN RETURN found; END IF;
    SELECT tenant_id INTO found FROM public.hotspot_session
     WHERE voucher_code IN (p_username, upper(p_username)) AND tenant_id IS NOT NULL
     ORDER BY id DESC LIMIT 1;
    IF found IS NOT NULL THEN RETURN found; END IF;
    mac := upper(regexp_replace(p_username, '[^0-9A-Fa-f]', '', 'g'));
    IF length(mac) = 12 AND p_username ~ '^[0-9A-Fa-f:.\- ]+$' THEN
        mac := regexp_replace(mac, '(..)(?!$)', '\1:', 'g');
        SELECT tenant_id INTO found FROM public.hotspot_session
         WHERE mac_address = mac AND tenant_id IS NOT NULL ORDER BY id DESC LIMIT 1;
        IF found IS NOT NULL THEN RETURN found; END IF;
    END IF;
    SELECT tenant_id INTO found FROM public.hotspot_session
     WHERE client_phone = p_username AND tenant_id IS NOT NULL ORDER BY id DESC LIMIT 1;
    RETURN found;
END $$;

-- Login entries: the binding of the work that writes them, else the username's owner.
CREATE OR REPLACE FUNCTION app.radius_login_entry_company() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NULL THEN
        BEGIN
            NEW.tenant_id := coalesce(app.tenant_id(), app.tenant_for_radius_username(NEW.username));
        EXCEPTION WHEN OTHERS THEN
            NULL;   -- never stop a RADIUS write
        END;
    END IF;
    RETURN NEW;
END $$;

-- Accounting: the router that sent it, else the username's login entry, else the binding.
CREATE OR REPLACE FUNCTION app.radius_accounting_company() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NULL THEN
        BEGIN
            NEW.tenant_id := coalesce(
                app.tenant_for_router_address(NEW.nasipaddress::text),
                (SELECT c.tenant_id FROM public.radcheck c WHERE c.username = NEW.username AND c.tenant_id IS NOT NULL LIMIT 1),
                app.tenant_id());
        EXCEPTION WHEN OTHERS THEN
            NULL;
        END;
    END IF;
    RETURN NEW;
END $$;

-- Login results: the company of the username's login entry, else of its session or account
-- (a refused login usually has no entry any more: the voucher expired).
CREATE OR REPLACE FUNCTION app.radius_postauth_company() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NULL THEN
        BEGIN
            NEW.tenant_id := coalesce(
                (SELECT c.tenant_id FROM public.radcheck c WHERE c.username = NEW.username AND c.tenant_id IS NOT NULL LIMIT 1),
                app.tenant_for_radius_username(NEW.username),
                app.tenant_id());
        EXCEPTION WHEN OTHERS THEN
            NULL;
        END;
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION app.radius_nas_company() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NULL THEN
        BEGIN
            NEW.tenant_id := coalesce(app.tenant_for_router_address(NEW.nasname), app.tenant_id());
        EXCEPTION WHEN OTHERS THEN
            NULL;
        END;
    END IF;
    RETURN NEW;
END $$;

DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['radcheck', 'radreply', 'radusergroup', 'radacct', 'radpostauth', 'nas'] LOOP
        IF to_regclass('public.' || t) IS NULL THEN
            RAISE NOTICE 'RADIUS_COMPANY table % is absent, skipped', t;
            CONTINUE;
        END IF;
        EXECUTE format('ALTER TABLE public.%I ADD COLUMN IF NOT EXISTS tenant_id uuid REFERENCES public.companies (id)', t);
        EXECUTE format('CREATE INDEX IF NOT EXISTS %I ON public.%I (tenant_id)', 'idx_' || t || '_tenant_id', t);
    END LOOP;
END $$;

DROP TRIGGER IF EXISTS trg_radius_company ON radcheck;
CREATE TRIGGER trg_radius_company BEFORE INSERT ON radcheck FOR EACH ROW EXECUTE FUNCTION app.radius_login_entry_company();
DROP TRIGGER IF EXISTS trg_radius_company ON radreply;
CREATE TRIGGER trg_radius_company BEFORE INSERT ON radreply FOR EACH ROW EXECUTE FUNCTION app.radius_login_entry_company();
DROP TRIGGER IF EXISTS trg_radius_company ON radusergroup;
CREATE TRIGGER trg_radius_company BEFORE INSERT ON radusergroup FOR EACH ROW EXECUTE FUNCTION app.radius_login_entry_company();
DROP TRIGGER IF EXISTS trg_radius_company ON radacct;
CREATE TRIGGER trg_radius_company BEFORE INSERT ON radacct FOR EACH ROW EXECUTE FUNCTION app.radius_accounting_company();
DROP TRIGGER IF EXISTS trg_radius_company ON radpostauth;
CREATE TRIGGER trg_radius_company BEFORE INSERT ON radpostauth FOR EACH ROW EXECUTE FUNCTION app.radius_postauth_company();
DROP TRIGGER IF EXISTS trg_radius_company ON nas;
CREATE TRIGGER trg_radius_company BEFORE INSERT ON nas FOR EACH ROW EXECUTE FUNCTION app.radius_nas_company();

-- Existing rows. Login entries first: login results are filled from them.
WITH owners AS (
    SELECT u.username, app.tenant_for_radius_username(u.username) AS tenant_id
      FROM (SELECT DISTINCT username FROM radcheck WHERE tenant_id IS NULL
            UNION SELECT DISTINCT username FROM radreply WHERE tenant_id IS NULL) u)
, c AS (UPDATE radcheck r SET tenant_id = o.tenant_id FROM owners o
         WHERE r.tenant_id IS NULL AND r.username = o.username AND o.tenant_id IS NOT NULL RETURNING 1)
UPDATE radreply r SET tenant_id = o.tenant_id FROM owners o
 WHERE r.tenant_id IS NULL AND r.username = o.username AND o.tenant_id IS NOT NULL;

UPDATE radusergroup g SET tenant_id = app.tenant_for_radius_username(g.username) WHERE g.tenant_id IS NULL;

UPDATE radacct a SET tenant_id = coalesce(
        app.tenant_for_router_address(a.nasipaddress::text),
        (SELECT c.tenant_id FROM radcheck c WHERE c.username = a.username AND c.tenant_id IS NOT NULL LIMIT 1))
 WHERE a.tenant_id IS NULL;

UPDATE radpostauth p SET tenant_id = c.tenant_id
  FROM (SELECT DISTINCT ON (username) username, tenant_id FROM radcheck WHERE tenant_id IS NOT NULL ORDER BY username) c
 WHERE p.tenant_id IS NULL AND p.username = c.username;

WITH owners AS (
    SELECT u.username, app.tenant_for_radius_username(u.username) AS tenant_id
      FROM (SELECT DISTINCT username FROM radpostauth WHERE tenant_id IS NULL) u)
UPDATE radpostauth p SET tenant_id = o.tenant_id FROM owners o
 WHERE p.tenant_id IS NULL AND p.username = o.username AND o.tenant_id IS NOT NULL;

UPDATE nas n SET tenant_id = app.tenant_for_router_address(n.nasname) WHERE n.tenant_id IS NULL;

DO $$
BEGIN
    RAISE NOTICE 'RADIUS_COMPANY radcheck usernames with/without company: %/%, radacct rows with/without: %/%, radpostauth with/without: %/%, nas with/without: %/%',
        (SELECT count(DISTINCT username) FROM radcheck WHERE tenant_id IS NOT NULL),
        (SELECT count(DISTINCT username) FROM radcheck WHERE tenant_id IS NULL),
        (SELECT count(*) FROM radacct WHERE tenant_id IS NOT NULL), (SELECT count(*) FROM radacct WHERE tenant_id IS NULL),
        (SELECT count(*) FROM radpostauth WHERE tenant_id IS NOT NULL), (SELECT count(*) FROM radpostauth WHERE tenant_id IS NULL),
        (SELECT count(*) FROM nas WHERE tenant_id IS NOT NULL), (SELECT count(*) FROM nas WHERE tenant_id IS NULL);
END $$;
