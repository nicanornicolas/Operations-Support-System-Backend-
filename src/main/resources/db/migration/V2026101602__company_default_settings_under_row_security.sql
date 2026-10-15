-- Creating a company (SYSADMIN, platform scope) fires trg_companies_default_settings, which adds the
-- company's tenant_settings row. Row security only accepts inserts for the bound company, so the
-- trigger binds to the new company for that one insert and then restores the previous binding.
CREATE OR REPLACE FUNCTION app.company_default_settings() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    previous text := current_setting('app.tenant_id', true);
BEGIN
    PERFORM set_config('app.tenant_id', NEW.id::text, true);
    INSERT INTO tenant_settings (tenant_id, status)
    VALUES (NEW.id, CASE WHEN NEW.is_active THEN 'ACTIVE' ELSE 'ONBOARDING' END)
    ON CONFLICT (tenant_id) DO NOTHING;
    PERFORM set_config('app.tenant_id', COALESCE(previous, ''), true);
    RETURN NEW;
END $$;