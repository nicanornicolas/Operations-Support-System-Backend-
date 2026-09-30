-- =============================================================================
-- R1 / M1 — tenancy helper functions (blueprint 4.2, 13.3). Definitions only:
-- no table is changed and nothing calls these until M3 attaches the triggers.
-- Idempotent (CREATE OR REPLACE).
--
-- Transition rule for R1 (application unchanged): the legacy company_id is
-- authoritative. The sync triggers keep tenant_id in step with it, never raise on
-- an unknown code (the row just stays tenant-less and is quarantined by the
-- backfill), and only raise when a single write sets both columns to different
-- companies. tenant_id becomes immutable in a later step, once the application
-- writes tenant_id itself (R2).
-- =============================================================================

CREATE SCHEMA IF NOT EXISTS app;

-- Session binding (set per transaction by the application from R2 on)
CREATE OR REPLACE FUNCTION app.tenant_id() RETURNS uuid
LANGUAGE sql STABLE PARALLEL SAFE AS
$$ SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid $$;

CREATE OR REPLACE FUNCTION app.is_platform() RETURNS boolean
LANGUAGE sql STABLE PARALLEL SAFE AS
$$ SELECT COALESCE(current_setting('app.scope', true), '') = 'PLATFORM' $$;

CREATE OR REPLACE FUNCTION app.investor_id() RETURNS uuid
LANGUAGE sql STABLE PARALLEL SAFE AS
$$ SELECT NULLIF(current_setting('app.investor_id', true), '')::uuid $$;

-- Company code -> companies.id, matched like TenantRegistry (case/whitespace-insensitive).
-- SECURITY DEFINER so the lookup keeps working once companies is row-secured (R3).
CREATE OR REPLACE FUNCTION app.company_id_for_code(p_code text) RETURNS uuid
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, public AS
$$ SELECT c.id FROM public.companies c
   WHERE p_code IS NOT NULL AND btrim(p_code) <> ''
     AND lower(btrim(c.code)) = lower(btrim(p_code)) $$;

CREATE OR REPLACE FUNCTION app.company_code_for_id(p_id uuid) RETURNS text
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, public AS
$$ SELECT c.code FROM public.companies c WHERE c.id = p_id $$;

-- Tables whose legacy company_id is a VARCHAR company code.
CREATE OR REPLACE FUNCTION app.sync_tenant_from_company_code() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    resolved  uuid := app.company_id_for_code(NEW.company_id);
    c_changed boolean;
    t_changed boolean;
BEGIN
    IF TG_OP = 'INSERT' THEN
        c_changed := NEW.company_id IS NOT NULL AND btrim(NEW.company_id) <> '';
        t_changed := NEW.tenant_id IS NOT NULL;
    ELSE
        c_changed := NEW.company_id IS DISTINCT FROM OLD.company_id;
        t_changed := NEW.tenant_id  IS DISTINCT FROM OLD.tenant_id;
    END IF;

    IF c_changed AND t_changed AND resolved IS NOT NULL
       AND NEW.tenant_id IS NOT NULL AND NEW.tenant_id <> resolved THEN
        RAISE EXCEPTION 'tenant_id/company_id disagree on %', TG_TABLE_NAME
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;

    IF c_changed AND NOT t_changed THEN
        NEW.tenant_id := resolved;                                   -- legacy writer: follow company_id
    ELSIF t_changed AND NEW.tenant_id IS NOT NULL AND NOT c_changed THEN
        NEW.company_id := app.company_code_for_id(NEW.tenant_id);    -- tenant-aware writer (R2)
    ELSIF c_changed AND t_changed AND resolved IS NOT NULL THEN
        NEW.tenant_id := resolved;                                   -- both set and agreeing
    END IF;

    IF TG_OP = 'INSERT' AND NEW.tenant_id IS NULL
       AND (NEW.company_id IS NULL OR btrim(NEW.company_id) = '') THEN
        NEW.tenant_id := app.tenant_id();                            -- session binding, if any (R2)
        IF NEW.tenant_id IS NOT NULL THEN
            NEW.company_id := app.company_code_for_id(NEW.tenant_id);
        END IF;
    END IF;
    RETURN NEW;
END $$;

-- Tables whose legacy company_id is already a UUID referencing companies(id).
CREATE OR REPLACE FUNCTION app.sync_tenant_from_company_uuid() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    c_changed boolean;
    t_changed boolean;
BEGIN
    IF TG_OP = 'INSERT' THEN
        c_changed := NEW.company_id IS NOT NULL;
        t_changed := NEW.tenant_id  IS NOT NULL;
    ELSE
        c_changed := NEW.company_id IS DISTINCT FROM OLD.company_id;
        t_changed := NEW.tenant_id  IS DISTINCT FROM OLD.tenant_id;
    END IF;

    IF c_changed AND t_changed AND NEW.company_id IS NOT NULL AND NEW.tenant_id IS NOT NULL
       AND NEW.company_id <> NEW.tenant_id THEN
        RAISE EXCEPTION 'tenant_id/company_id disagree on %', TG_TABLE_NAME
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;

    IF c_changed AND NOT t_changed THEN
        NEW.tenant_id := NEW.company_id;
    ELSIF t_changed AND NOT c_changed THEN
        NEW.company_id := NEW.tenant_id;
    END IF;

    IF TG_OP = 'INSERT' AND NEW.tenant_id IS NULL AND NEW.company_id IS NULL THEN
        NEW.tenant_id  := app.tenant_id();
        NEW.company_id := NEW.tenant_id;
    END IF;
    RETURN NEW;
END $$;

-- Stamps tenant_id from the session on insert when nothing else set it (tables with no
-- legacy company column; attached in M3 where no parent can supply the tenant).
CREATE OR REPLACE FUNCTION app.stamp_tenant() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.tenant_id IS NULL THEN
        NEW.tenant_id := app.tenant_id();
    END IF;
    RETURN NEW;
END $$;

-- Append-only tables (revenue facts etc., later stages).
CREATE OR REPLACE FUNCTION app.forbid_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only (use a reversing entry)', TG_TABLE_NAME
        USING ERRCODE = 'integrity_constraint_violation';
END $$;

-- The only way row security is ever switched on for a tenant table (used from R3).
CREATE OR REPLACE PROCEDURE app.secure_tenant_table(p_table regclass)
LANGUAGE plpgsql AS $$
BEGIN
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', p_table);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', p_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_select ON %s', p_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_insert ON %s', p_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_update ON %s', p_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_delete ON %s', p_table);
    EXECUTE format($p$CREATE POLICY tenant_select ON %s FOR SELECT TO ibs_app
        USING (tenant_id = (SELECT app.tenant_id()) OR (SELECT app.is_platform()))$p$, p_table);
    EXECUTE format($p$CREATE POLICY tenant_insert ON %s FOR INSERT TO ibs_app
        WITH CHECK (tenant_id = (SELECT app.tenant_id()))$p$, p_table);
    EXECUTE format($p$CREATE POLICY tenant_update ON %s FOR UPDATE TO ibs_app
        USING (tenant_id = (SELECT app.tenant_id()))
        WITH CHECK (tenant_id = (SELECT app.tenant_id()))$p$, p_table);
    EXECUTE format($p$CREATE POLICY tenant_delete ON %s FOR DELETE TO ibs_app
        USING (tenant_id = (SELECT app.tenant_id()))$p$, p_table);
END $$;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT USAGE ON SCHEMA app TO ibs_app;
        GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA app TO ibs_app;
    END IF;
END $$;
