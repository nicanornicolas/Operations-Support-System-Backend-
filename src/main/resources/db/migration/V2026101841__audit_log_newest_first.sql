-- BE-24: the audit pages now load one page at a time, newest first, per company. These indexes let
-- the database read just that page instead of sorting the whole log.
-- platform_audit_log already has idx_platform_audit_log_access_time.

CREATE INDEX IF NOT EXISTS idx_audit_log_company_time ON public.audit_log (company_id, access_time DESC);
CREATE INDEX IF NOT EXISTS idx_audit_log_time ON public.audit_log (access_time DESC);
