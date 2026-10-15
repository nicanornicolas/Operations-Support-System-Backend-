-- Wave 7, stage 7.3, preparation: nothing is secured by this migration.
--
-- Stage 7.3 puts the RADIUS tables under row security for the application: a company then
-- sees and changes only its own login entries and sessions. Two things must be true first.
--
-- 1. A username can move between companies (a device or phone that buys from a second
--    company). The application rewrites login entries as "delete the username's entries,
--    insert the new ones". Under row security the delete does not see the old company's
--    entries, and the insert then collides with them (radcheck allows one row per username
--    and setting). app.radius_claim_usernames moves a username's entries to the company
--    that is about to write them; the application calls it before every rewrite. Deleting
--    alone never claims: a company clearing an expired entry must not remove the entry the
--    customer now has with another company.
--
-- 2. Every application write must come from work bound to the row's company. Until the
--    tables are secured, a write shadow records each application write that row security
--    would have refused (insert) or silently skipped (update, delete). The hourly
--    RADIUS_SHADOW log line reports it. Stage 7.3 is released after days with none.

CREATE OR REPLACE FUNCTION app.radius_claim_usernames(p_usernames text[]) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
DECLARE
    mine  uuid := app.tenant_id();
    moved integer := 0;
    n     integer;
BEGIN
    IF mine IS NULL OR p_usernames IS NULL THEN
        RETURN 0;   -- no company bound: nothing to claim for
    END IF;
    UPDATE public.radcheck SET tenant_id = mine
     WHERE username = ANY (p_usernames) AND tenant_id IS DISTINCT FROM mine;
    GET DIAGNOSTICS n = ROW_COUNT; moved := moved + n;
    UPDATE public.radreply SET tenant_id = mine
     WHERE username = ANY (p_usernames) AND tenant_id IS DISTINCT FROM mine;
    GET DIAGNOSTICS n = ROW_COUNT; moved := moved + n;
    UPDATE public.radusergroup SET tenant_id = mine
     WHERE username = ANY (p_usernames) AND tenant_id IS DISTINCT FROM mine;
    GET DIAGNOSTICS n = ROW_COUNT; moved := moved + n;
    RETURN moved;
END $$;

-- What row security would have done to an application write. One row per kind of problem,
-- counted; only problems are recorded, so a healthy system writes nothing here.
CREATE TABLE IF NOT EXISTS app.radius_write_shadow (
    table_name      text        NOT NULL,
    operation       text        NOT NULL,
    scope           text        NOT NULL,   -- how the work was bound: TENANT, PLATFORM, NONE
    problem         text        NOT NULL,   -- other_company | no_company_on_row
    times           bigint      NOT NULL DEFAULT 1,
    sample_username text,
    first_seen      timestamptz NOT NULL DEFAULT now(),
    last_seen       timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (table_name, operation, scope, problem)
);

CREATE OR REPLACE FUNCTION app.radius_write_shadow() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, app, pg_temp AS $$
DECLARE
    row_company uuid;
    row_user    text;
    mine        uuid;
    platform    boolean;
    v_problem   text;
BEGIN
    -- only the application's own statements; FreeRADIUS and migrations are not under these rules
    IF session_user <> 'ibs_app' OR pg_trigger_depth() > 1 THEN
        RETURN NULL;
    END IF;
    IF TG_OP = 'DELETE' THEN
        row_company := OLD.tenant_id; row_user := OLD.username;
    ELSE
        row_company := NEW.tenant_id; row_user := NEW.username;
        -- a company change is the claim above or the "follows latest company" trigger
        IF TG_OP = 'UPDATE' AND OLD.tenant_id IS DISTINCT FROM NEW.tenant_id THEN
            RETURN NULL;
        END IF;
    END IF;
    mine := app.tenant_id();
    platform := coalesce(app.is_platform(), false);
    IF row_company IS NOT NULL AND row_company = mine THEN
        RETURN NULL;                              -- allowed
    ELSIF row_company IS NULL AND platform THEN
        RETURN NULL;                              -- allowed: platform keeps rows without a company
    ELSIF row_company IS NULL THEN
        v_problem := 'no_company_on_row';
    ELSE
        v_problem := 'other_company';
    END IF;
    -- only a problem reaches this block, so healthy writes open no sub-transaction
    BEGIN
        INSERT INTO app.radius_write_shadow AS s (table_name, operation, scope, problem, sample_username)
        VALUES (TG_TABLE_NAME, TG_OP,
                CASE WHEN mine IS NOT NULL THEN 'TENANT' WHEN platform THEN 'PLATFORM' ELSE 'NONE' END,
                v_problem, row_user)
        ON CONFLICT (table_name, operation, scope, problem)
        DO UPDATE SET times = s.times + 1, last_seen = now(), sample_username = EXCLUDED.sample_username;
    EXCEPTION WHEN OTHERS THEN
        NULL;   -- the shadow never stops a RADIUS write
    END;
    RETURN NULL;
END $$;

DO $$
DECLARE
    t text;
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_migrator' AND rolbypassrls) THEN
        ALTER FUNCTION app.radius_claim_usernames(text[]) OWNER TO ibs_migrator;
        ALTER FUNCTION app.radius_write_shadow() OWNER TO ibs_migrator;
        -- the shadow function writes its findings with this role's rights
        GRANT SELECT, INSERT, UPDATE ON app.radius_write_shadow TO ibs_migrator;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT EXECUTE ON FUNCTION app.radius_claim_usernames(text[]) TO ibs_app;
        GRANT SELECT ON app.radius_write_shadow TO ibs_app;
    END IF;
    -- nas has no username and the application does not write it
    FOREACH t IN ARRAY ARRAY['radcheck', 'radreply', 'radusergroup', 'radacct', 'radpostauth'] LOOP
        IF to_regclass('public.' || t) IS NULL THEN
            CONTINUE;
        END IF;
        EXECUTE format('DROP TRIGGER IF EXISTS trg_radius_write_shadow ON public.%I', t);
        EXECUTE format('CREATE TRIGGER trg_radius_write_shadow AFTER INSERT OR UPDATE OR DELETE ON public.%I '
                    || 'FOR EACH ROW EXECUTE FUNCTION app.radius_write_shadow()', t);
    END LOOP;
END $$;
