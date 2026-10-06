-- The company becomes mandatory (tenancy step 2 / D2).
--
-- Every table that has a company column (tenant_id) refuses a row without one from now on.
-- The column has been filled by triggers since V2026093003 and watched daily since
-- 2026-10-04; this turns "always filled" into a rule the database enforces.
--
-- This migration never stops the application from starting:
--   * a table that still holds a row without a company is LEFT AS IT IS and reported
--     (WARNING "COMPANY_NOT_MANDATORY ..."), so one stray row cannot block a deploy;
--   * a table that cannot be locked within 10 seconds is skipped and reported the same way.
-- Skipped tables are listed by scripts/db/verify_state.sql (section 4b) and are made
-- mandatory by a later migration once their rows are fixed.
--
-- No long lock: the rule is first added unchecked, then checked while the table stays
-- usable, and only then is the column made mandatory (PostgreSQL then skips its own scan).

-- 1. Events that belong to no company live in platform_audit_log, not in audit_log.
SELECT app.move_platform_audit_rows();

-- 2. Every company-owned table except users.
DO $$
DECLARE
    t         record;
    missing   bigint;
    done      int := 0;
    skipped   int := 0;
BEGIN
    SET LOCAL lock_timeout = '10s';
    FOR t IN
        SELECT c.relname AS table_name
          FROM pg_class c
          JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
          JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id'
                              AND NOT a.attisdropped AND NOT a.attnotnull
         WHERE c.relkind IN ('r', 'p')
           AND c.relname <> 'users'
           AND c.relname NOT LIKE '\_%'            -- _tenant_quarantine and other work tables
         ORDER BY c.relname
    LOOP
        BEGIN
            EXECUTE format('SELECT count(*) FROM public.%I WHERE tenant_id IS NULL', t.table_name) INTO missing;
            IF missing > 0 THEN
                RAISE WARNING 'COMPANY_NOT_MANDATORY table=% reason=rows_without_company rows=%', t.table_name, missing;
                skipped := skipped + 1;
                CONTINUE;
            END IF;
            EXECUTE format('ALTER TABLE public.%I ADD CONSTRAINT %I CHECK (tenant_id IS NOT NULL) NOT VALID',
                           t.table_name, 'tmp_tenant_required_' || t.table_name);
            EXECUTE format('ALTER TABLE public.%I VALIDATE CONSTRAINT %I',
                           t.table_name, 'tmp_tenant_required_' || t.table_name);
            EXECUTE format('ALTER TABLE public.%I ALTER COLUMN tenant_id SET NOT NULL', t.table_name);
            EXECUTE format('ALTER TABLE public.%I DROP CONSTRAINT %I',
                           t.table_name, 'tmp_tenant_required_' || t.table_name);
            done := done + 1;
        EXCEPTION
            WHEN lock_not_available THEN
                RAISE WARNING 'COMPANY_NOT_MANDATORY table=% reason=table_busy', t.table_name;
                skipped := skipped + 1;
            WHEN check_violation THEN
                -- a row without a company arrived between the count and the check
                RAISE WARNING 'COMPANY_NOT_MANDATORY table=% reason=rows_without_company', t.table_name;
                skipped := skipped + 1;
        END;
    END LOOP;
    RAISE NOTICE 'COMPANY_MANDATORY tables_made_mandatory=% tables_skipped=%', done, skipped;
END $$;

-- 3. users: mandatory for everyone who works inside a company. Without a company may be:
--    a SYSADMIN, an investor's login, a deleted account, or a retired one (inactive and
--    cannot log in). Same exceptions as chk_platform_role_no_company (V2026100401).
DO $$
DECLARE
    violators bigint;
BEGIN
    SET LOCAL lock_timeout = '10s';
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.users'::regclass
                                             AND conname = 'chk_users_company_required') THEN
        RETURN;
    END IF;
    SELECT count(*) INTO violators
      FROM users
     WHERE NOT (tenant_id IS NOT NULL
                OR role_key IN ('SYSADMIN', 'INVESTOR')
                OR deleted_at IS NOT NULL
                OR (isactive IS FALSE AND can_login IS FALSE));
    IF violators > 0 THEN
        RAISE WARNING 'COMPANY_NOT_MANDATORY table=users reason=rows_without_company rows=%', violators;
        RETURN;
    END IF;
    BEGIN
        ALTER TABLE users ADD CONSTRAINT chk_users_company_required
            CHECK (tenant_id IS NOT NULL
                   OR role_key IN ('SYSADMIN', 'INVESTOR')
                   OR deleted_at IS NOT NULL
                   OR (isactive IS FALSE AND can_login IS FALSE)) NOT VALID;
        ALTER TABLE users VALIDATE CONSTRAINT chk_users_company_required;
    EXCEPTION
        WHEN lock_not_available THEN
            RAISE WARNING 'COMPANY_NOT_MANDATORY table=users reason=table_busy';
        WHEN check_violation THEN
            RAISE WARNING 'COMPANY_NOT_MANDATORY table=users reason=rows_without_company';
    END;
END $$;
