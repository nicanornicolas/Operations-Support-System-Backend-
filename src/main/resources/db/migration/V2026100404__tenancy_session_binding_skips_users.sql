-- =============================================================================
-- Tenancy R2, Tier 3.1: the application now tells the database which company each
-- transaction belongs to (app.tenant_id). A new record that names no company takes the
-- company of the transaction; that is the intended safety net for company-owned data.
--
-- User accounts are the exception: an account without a company is deliberate (SYSADMIN,
-- investors). Without this change, a SYSADMIN working inside one company who creates
-- another SYSADMIN would have that company stamped on the new account, and the binding
-- rule chk_platform_role_no_company would reject it. The application always names the
-- company of a new staff or customer account itself (CompanyAssignment).
--
-- Same function as V2026093001 with one added condition (TG_TABLE_NAME <> 'users').
-- Idempotent.
-- =============================================================================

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
       AND (NEW.company_id IS NULL OR btrim(NEW.company_id) = '')
       AND TG_TABLE_NAME <> 'users' THEN                             -- accounts never inherit a company
        NEW.tenant_id := app.tenant_id();                            -- session binding, if any (R2)
        IF NEW.tenant_id IS NOT NULL THEN
            NEW.company_id := app.company_code_for_id(NEW.tenant_id);
        END IF;
    END IF;
    RETURN NEW;
END $$;
