-- =============================================================================
-- RB-4 — binding invariant cleanup + validation (D-RB4).
--
-- V2026100302 added chk_platform_role_no_company NOT VALID: SYSADMIN has no company,
-- every tenant-bound staff role has exactly one, INVESTOR is exempt (global party).
-- This migration validates the constraint *only when the table is clean*, so a deploy
-- can never crash-loop on pre-existing rows that still lack a company assignment.
--
-- It is deliberately defensive: if any row violates the invariant it raises a WARNING
-- and leaves the constraint NOT VALID for a later cleanup migration, rather than
-- failing the application start. Run scripts/db/rb4_binding_violations.sql first to
-- see the offenders.
--
-- Additive; never edits V2026100302. Numbered after V2026100306.
-- =============================================================================

DO $$
DECLARE
    violating int;
BEGIN
    SELECT count(*) INTO violating
      FROM users u
     WHERE u.role_key IS NOT NULL
       AND u.role_key <> 'INVESTOR'
       AND ((u.role_key = 'SYSADMIN') <> (u.company_id IS NULL));

    IF violating = 0 THEN
        ALTER TABLE users VALIDATE CONSTRAINT chk_platform_role_no_company;
        RAISE NOTICE 'RB-4: chk_platform_role_no_company validated';
    ELSE
        RAISE WARNING 'RB-4: chk_platform_role_no_company left NOT VALID — % row(s) violate the binding invariant; run scripts/db/rb4_binding_violations.sql', violating;
    END IF;
END $$;
