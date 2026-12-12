-- Row security wave 6: audit log, SMS queue, company settings, company role permissions.
-- NOT a Flyway migration yet (rehearsal copy only).
CALL app.secure_tenant_table('audit_log');
CALL app.secure_tenant_table('sms_messages');
CALL app.secure_tenant_table('tenant_settings');
CALL app.secure_tenant_table('tenant_role_permissions');

-- A new company's settings row is created by the trigger on companies, in platform scope
-- (only the platform creates companies). Platform scope may therefore add a settings row;
-- it still cannot change or remove one.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        RETURN;
    END IF;
    DROP POLICY IF EXISTS platform_provisions ON tenant_settings;
    CREATE POLICY platform_provisions ON tenant_settings FOR INSERT TO ibs_app
        WITH CHECK ((SELECT app.is_platform()));
END $$;
