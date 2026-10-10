-- Wave 7, before stage 7.2: all of a username's login entries belong to one company.
--
-- The application replaces login entries one setting at a time (password, expiry, data
-- limit, ...). A customer who buys from a second company could end up with the password
-- filed under the new company and the expiry still under the old one. Once FreeRADIUS
-- only reads the entries of the router's company (7.2), it would then find the password
-- but not the expiry. From now on, when an entry is written for a company, every other
-- entry of that username moves to the same company: the latest purchase decides, as it
-- already does for the entries' values.
--
-- The move runs with the migration user's rights so that it also works once the RADIUS
-- tables are under row security (7.3), where a company cannot see the old company's rows.

CREATE OR REPLACE FUNCTION app.radius_username_follows_company() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
BEGIN
    IF NEW.tenant_id IS NULL OR NEW.username IS NULL THEN
        RETURN NULL;
    END IF;
    BEGIN
        UPDATE public.radcheck SET tenant_id = NEW.tenant_id
         WHERE username = NEW.username AND tenant_id IS DISTINCT FROM NEW.tenant_id;
        UPDATE public.radreply SET tenant_id = NEW.tenant_id
         WHERE username = NEW.username AND tenant_id IS DISTINCT FROM NEW.tenant_id;
    EXCEPTION WHEN OTHERS THEN
        NULL;   -- never stop the write that triggered it
    END;
    RETURN NULL;
END $$;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_migrator' AND rolbypassrls) THEN
        ALTER FUNCTION app.radius_username_follows_company() OWNER TO ibs_migrator;
    END IF;
END $$;

DROP TRIGGER IF EXISTS trg_radius_username_follows_company ON radcheck;
CREATE TRIGGER trg_radius_username_follows_company AFTER INSERT ON radcheck
    FOR EACH ROW EXECUTE FUNCTION app.radius_username_follows_company();
DROP TRIGGER IF EXISTS trg_radius_username_follows_company ON radreply;
CREATE TRIGGER trg_radius_username_follows_company AFTER INSERT ON radreply
    FOR EACH ROW EXECUTE FUNCTION app.radius_username_follows_company();

-- Usernames already split: all entries take the company of the most recently written one.
WITH latest AS (
    SELECT DISTINCT ON (username) username, tenant_id
      FROM (SELECT username, tenant_id, id FROM radcheck WHERE tenant_id IS NOT NULL
            UNION ALL
            SELECT username, tenant_id, id FROM radreply WHERE tenant_id IS NOT NULL) e
     ORDER BY username, id DESC)
, c AS (UPDATE radcheck r SET tenant_id = l.tenant_id FROM latest l
         WHERE r.username = l.username AND r.tenant_id IS DISTINCT FROM l.tenant_id RETURNING 1)
UPDATE radreply r SET tenant_id = l.tenant_id FROM latest l
 WHERE r.username = l.username AND r.tenant_id IS DISTINCT FROM l.tenant_id;
