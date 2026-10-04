-- =============================================================================
-- RB-0 — role_key registry foundation (plan section 4 / D-RB1).
--
-- Layers an authoritative `role_key` identity over the immutable six stored codes
-- (SYSADMIN, 01..05) and their CHECKs. Additive and re-runnable; application
-- behaviour is unchanged: `role` stays the stored compatibility value, the
-- backfill/trigger is the only writer of `role_key`, and the legacy CHECKs and
-- vocabulary are left untouched.
--
-- Numbered strictly after V2026100301 (canonical_system_user_role_codes).
-- Do NOT edit V2026092904 / V2026093004 / V2026093005 / V2026100201 / V2026100301.
-- =============================================================================

-- 1. Canonical identity columns. Nullable until the backfill is proven in prod.
ALTER TABLE roles ADD COLUMN IF NOT EXISTS role_key text;
ALTER TABLE users ADD COLUMN IF NOT EXISTS role_key text;

-- Role metadata for later stages (class G roles stay global).
ALTER TABLE roles ADD COLUMN IF NOT EXISTS principal_type text NOT NULL DEFAULT 'STAFF';
ALTER TABLE roles ADD COLUMN IF NOT EXISTS scope_level text;

-- One role_key per role definition; many users share a key. The partial predicate
-- keeps NULL (pre-backfill) legal.
CREATE UNIQUE INDEX IF NOT EXISTS uq_roles_role_key
    ON roles (role_key) WHERE role_key IS NOT NULL;

-- 2. Registry: stored code -> role_key, 1:1 with the six live codes.
CREATE TABLE IF NOT EXISTS role_legacy_codes (
    stored_code text PRIMARY KEY,
    role_key    text NOT NULL,
    CONSTRAINT ck_role_legacy_codes_key CHECK (role_key IN (
        'SYSADMIN', 'COMPANY_ADMIN', 'MANAGEMENT', 'FINANCE_MANAGER',
        'CUSTOMER_SERVICE', 'FINANCE_OFFICER', 'INVESTOR', 'CUSTOMER'))
);

INSERT INTO role_legacy_codes (stored_code, role_key) VALUES
    ('SYSADMIN', 'SYSADMIN'),
    ('01', 'COMPANY_ADMIN'),
    ('02', 'MANAGEMENT'),
    ('03', 'FINANCE_MANAGER'),
    ('04', 'INVESTOR'),
    ('05', 'CUSTOMER')
ON CONFLICT (stored_code) DO UPDATE SET role_key = EXCLUDED.role_key;

-- 3. Delegation matrix (D-RB5) keyed on role_key. Not consumed until RB-4, when it
--    supersedes system_user_role_assignable. It intentionally omits COMPANY_ADMIN ->
--    INVESTOR (INVESTOR is a global party created by SYSADMIN, D-RB5); the legacy
--    table still grants ('01','04') until RB-4 reconciles the two.
CREATE TABLE IF NOT EXISTS role_assignable (
    assigner_role_key   text NOT NULL,
    assignable_role_key text NOT NULL,
    PRIMARY KEY (assigner_role_key, assignable_role_key)
);

INSERT INTO role_assignable (assigner_role_key, assignable_role_key) VALUES
    ('SYSADMIN', 'COMPANY_ADMIN'),
    ('SYSADMIN', 'MANAGEMENT'),
    ('SYSADMIN', 'FINANCE_MANAGER'),
    ('SYSADMIN', 'CUSTOMER_SERVICE'),
    ('SYSADMIN', 'INVESTOR'),
    ('COMPANY_ADMIN', 'MANAGEMENT'),
    ('COMPANY_ADMIN', 'FINANCE_MANAGER'),
    ('COMPANY_ADMIN', 'CUSTOMER_SERVICE')
ON CONFLICT DO NOTHING;

-- 4. Per-tenant narrowing overrides (D-RB8 / RB-3b). A row is an override; absent means
--    inherit the global catalog, and an override may only turn a catalog flag off.
CREATE TABLE IF NOT EXISTS tenant_role_permissions (
    tenant_id  uuid NOT NULL REFERENCES companies(id),
    role_key   text NOT NULL,
    menu_id    bigint NOT NULL REFERENCES menu_items(idxno),
    can_view   boolean NOT NULL DEFAULT true,
    can_create boolean NOT NULL DEFAULT true,
    can_edit   boolean NOT NULL DEFAULT true,
    can_delete boolean NOT NULL DEFAULT true,
    PRIMARY KEY (tenant_id, role_key, menu_id)
);

CREATE INDEX IF NOT EXISTS idx_tenant_role_permissions_role
    ON tenant_role_permissions (role_key);

-- RLS like every class-T table (blueprint app.secure_tenant_table). Guarded so the
-- migration is safe where the helper or the runtime role does not exist yet.
DO $$
BEGIN
    IF to_regprocedure('app.secure_tenant_table(regclass)') IS NOT NULL
       AND to_regclass('public.tenant_role_permissions') IS NOT NULL
       AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        CALL app.secure_tenant_table('public.tenant_role_permissions'::regclass);
    END IF;
END $$;

-- 5. Backfill role_key for every row, including soft-deleted users. Role-member counts
--    exclude deleted_at IS NOT NULL elsewhere; the identity itself is backfilled.
--    roles is tiny, so it is a single statement; the users backfill is batched by
--    idxno so a large table is not rewritten in one statement. (On this database the
--    users table is small; if it ever grows, move the users loop to its own
--    out-of-transaction backfill job so row locks are released per batch.)
UPDATE roles r
   SET role_key = l.role_key
  FROM role_legacy_codes l
 WHERE r.role_code = l.stored_code
   AND r.role_key IS DISTINCT FROM l.role_key;

DO $$
DECLARE
    batch_size constant int := 5000;
    affected   int;
BEGIN
    LOOP
        UPDATE users u
           SET role_key = l.role_key
          FROM role_legacy_codes l
         WHERE u.idxno IN (
                   SELECT u2.idxno
                     FROM users u2
                     JOIN role_legacy_codes l2 ON l2.stored_code = u2.role
                    WHERE u2.role_key IS NULL
                    ORDER BY u2.idxno
                    LIMIT batch_size
               )
           AND l.stored_code = u.role;
        GET DIAGNOSTICS affected = ROW_COUNT;
        EXIT WHEN affected = 0;
    END LOOP;
END $$;

-- Rows that cannot be mapped (zero matches) are surfaced for review, never guessed.
CREATE OR REPLACE VIEW v_role_key_backfill_review AS
SELECT 'roles'::text AS source, r.idxno::text AS row_id, r.role_code AS stored_code, NULL::text AS username
  FROM roles r
  LEFT JOIN role_legacy_codes l ON l.stored_code = r.role_code
 WHERE r.role_key IS NULL
UNION ALL
SELECT 'users', u.idxno::text, u.role, u.username
  FROM users u
  LEFT JOIN role_legacy_codes l ON l.stored_code = u.role
 WHERE u.role_key IS NULL;

-- 6. role stays a derived compatibility value written from role_key. Existing writers
--    that only set `role` still get a role_key; role_key-only identities (no stored code
--    yet) fail loudly instead of silently violating ck_users_role_canonical.
CREATE OR REPLACE FUNCTION app.sync_user_role_key() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    derived_key  text;
    derived_code text;
BEGIN
    IF TG_OP = 'UPDATE'
       AND NEW.role IS NOT DISTINCT FROM OLD.role
       AND NEW.role_key IS NOT DISTINCT FROM OLD.role_key THEN
        -- Unrelated-column update: skip the registry lookup entirely.
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE' AND NEW.role IS DISTINCT FROM OLD.role THEN
        -- Legacy writer changed `role` (role_key is not even in the SET list): follow it.
        SELECT l.role_key INTO derived_key
          FROM role_legacy_codes l
         WHERE l.stored_code = UPPER(BTRIM(NEW.role));
        NEW.role_key := derived_key;
        RETURN NEW;
    END IF;

    IF NEW.role_key IS NULL THEN
        SELECT l.role_key INTO derived_key
          FROM role_legacy_codes l
         WHERE l.stored_code = UPPER(BTRIM(NEW.role));
        NEW.role_key := derived_key;
        RETURN NEW;
    END IF;

    -- role_key-driven write (or a row that already has one): role is the derived value.
    SELECT l.stored_code INTO derived_code
      FROM role_legacy_codes l
     WHERE l.role_key = NEW.role_key;
    IF derived_code IS NULL THEN
        RAISE EXCEPTION 'role_key % has no stored compatibility code yet', NEW.role_key
            USING ERRCODE = 'check_violation';
    END IF;
    NEW.role := derived_code;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_sync_user_role_key ON users;
CREATE TRIGGER trg_sync_user_role_key
    BEFORE INSERT OR UPDATE ON users
    FOR EACH ROW EXECUTE FUNCTION app.sync_user_role_key();

-- 7. Binding invariant (D-RB4): SYSADMIN has no company; every tenant-bound staff role
--    has exactly one. INVESTOR is a global party (D-17, optionally company-linked) so it
--    is exempt. company_id is authoritative until M6b; NOT VALID until cleanup, then
--    validated in RB-4.
ALTER TABLE users DROP CONSTRAINT IF EXISTS chk_platform_role_no_company;
ALTER TABLE users ADD CONSTRAINT chk_platform_role_no_company
    CHECK (
        role_key IS NULL
        OR role_key = 'INVESTOR'
        OR (role_key = 'SYSADMIN') = (company_id IS NULL)
    ) NOT VALID;
