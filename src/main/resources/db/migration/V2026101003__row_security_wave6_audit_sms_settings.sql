-- Row security, wave 6: audit log, SMS queue, company settings, company role permissions
-- (tenancy step 4). After it every table with a company column is secured.
--
-- Rehearsed 2026-10-10 on the production copy with waves 1 to 6 secured and a
-- production-like start (profile prod, seeder and every job on) for five minutes: company
-- created from "all companies" (its settings row made by the trigger), sign-in and a wrong
-- password, a company admin's expense, fee terms and branding changed from "all companies",
-- the audit screens per caller, the company status card. No refusal, no failed audit line.
-- Needs, deployed first: audit lines and SMS written under their own company (AuditLogService,
-- SmsService, CompanyWork using its own connection inside a transaction).
--
-- The way back for one table, no deploy needed:
--   CALL app.unsecure_tenant_table('audit_log');

CALL app.secure_tenant_table('audit_log');
CALL app.secure_tenant_table('sms_messages');
CALL app.secure_tenant_table('tenant_settings');
CALL app.secure_tenant_table('tenant_role_permissions');

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        RETURN;
    END IF;
    DROP POLICY IF EXISTS platform_provisions ON tenant_settings;
    CREATE POLICY platform_provisions ON tenant_settings FOR INSERT TO ibs_app
        WITH CHECK ((SELECT app.is_platform()));
END $$;
