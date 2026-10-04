-- =============================================================================
-- V2026100405 — Tenancy R2 (Tier 3.2): company-less audit rows move to platform_audit_log.
--
-- audit_log holds company events; rows with no company (SYSADMIN and system events,
-- sign-ins that resolve to no company) belong in platform_audit_log. From this release
-- the application writes them there directly.
--
-- app.move_platform_audit_rows() moves every audit_log row without a company, keeping
-- the original id in legacy_audit_idxno and the original text company value (some rows
-- carry '' or a code that no longer exists) in legacy_company_id. It is safe to call
-- again: M6b calls it once more before audit_log.tenant_id becomes mandatory, to pick up
-- rows written by an older application instance during the deploy.
--
-- Additive and idempotent. Nothing is deleted without being copied in the same statement.
-- =============================================================================

ALTER TABLE platform_audit_log ADD COLUMN IF NOT EXISTS legacy_company_id VARCHAR(50);

CREATE OR REPLACE FUNCTION app.move_platform_audit_rows() RETURNS bigint
LANGUAGE plpgsql AS $$
DECLARE
    moved_rows bigint;
BEGIN
    WITH moved AS (
        DELETE FROM audit_log
         WHERE tenant_id IS NULL
        RETURNING idxno, username, module, sub_module, action_description, action,
                  access_time, access_to, station_id, company_id
    )
    INSERT INTO platform_audit_log (username, module, sub_module, action_description, action,
                                    access_time, access_to, station_id, legacy_audit_idxno, legacy_company_id)
    SELECT username, module, sub_module, action_description, action,
           access_time, access_to, station_id, idxno, NULLIF(btrim(company_id), '')
      FROM moved;
    GET DIAGNOSTICS moved_rows = ROW_COUNT;
    RETURN moved_rows;
END $$;

DO $$
DECLARE
    moved_rows bigint := app.move_platform_audit_rows();
BEGIN
    RAISE NOTICE 'platform audit: % company-less audit_log row(s) moved to platform_audit_log', moved_rows;
END $$;
