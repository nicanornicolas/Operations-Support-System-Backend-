-- =============================================================================
-- R1 / M2 — tenant configuration (blueprint 4.3, 4.8, 16.2; naming decision 2026-09-29).
-- Additive only; the application keeps working unchanged. Idempotent.
--
--   companies.slug         lowercase name used for subdomain-free naming (router names
--                          become <company-slug>-<station-slug>); filled from the name.
--                          A company created by today's code gets one automatically.
--   companies.entity_type  ISP_TENANT | PLATFORM_ENTITY (at most one platform entity).
--   companies.code         format check: existing CMP-XXX-000 codes and new CMP-0000 codes.
--   tenant_settings        one row per company (currency, timezone, status, ...).
--   tenant_network_blocks  management-tunnel address blocks per company (filled later).
--   platform_audit_log     SYSADMIN/system events. Created empty: existing company-less
--                          audit rows move here in R2, with the audit screen change.
-- =============================================================================

-- ---------------------------------------------------------------- companies
ALTER TABLE companies ADD COLUMN IF NOT EXISTS slug VARCHAR(50);
ALTER TABLE companies ADD COLUMN IF NOT EXISTS entity_type VARCHAR(20) NOT NULL DEFAULT 'ISP_TENANT';

CREATE OR REPLACE FUNCTION app.slugify(p text) RETURNS text
LANGUAGE sql IMMUTABLE AS
$$ SELECT NULLIF(btrim(regexp_replace(lower(COALESCE(p, '')), '[^a-z0-9]+', '-', 'g'), '-'), '') $$;

-- Unique slug from the name; suffix -2, -3, ... on collision.
CREATE OR REPLACE FUNCTION app.company_default_slug() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    base text;
    candidate text;
    n int := 1;
BEGIN
    IF NEW.slug IS NOT NULL AND btrim(NEW.slug) <> '' THEN
        NEW.slug := app.slugify(NEW.slug);
        RETURN NEW;
    END IF;
    base := COALESCE(app.slugify(NEW.name), app.slugify(NEW.code), 'company');
    base := left(base, 45);
    candidate := base;
    WHILE EXISTS (SELECT 1 FROM companies c WHERE c.slug = candidate AND c.id IS DISTINCT FROM NEW.id) LOOP
        n := n + 1;
        candidate := base || '-' || n;
    END LOOP;
    NEW.slug := candidate;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS trg_companies_default_slug ON companies;
CREATE TRIGGER trg_companies_default_slug BEFORE INSERT OR UPDATE OF slug, name ON companies
    FOR EACH ROW WHEN (NEW.slug IS NULL OR btrim(NEW.slug) = '')
    EXECUTE FUNCTION app.company_default_slug();

-- Backfill existing companies (fires the trigger; names are unique today).
UPDATE companies SET slug = NULL WHERE slug IS NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_companies_slug') THEN
        ALTER TABLE companies ADD CONSTRAINT uq_companies_slug UNIQUE (slug);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_companies_slug_format') THEN
        ALTER TABLE companies ADD CONSTRAINT ck_companies_slug_format
            CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_companies_entity_type') THEN
        ALTER TABLE companies ADD CONSTRAINT ck_companies_entity_type
            CHECK (entity_type IN ('ISP_TENANT', 'PLATFORM_ENTITY'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_companies_code_format') THEN
        ALTER TABLE companies ADD CONSTRAINT ck_companies_code_format
            CHECK (code ~ '^CMP-([A-Z]{3}-[0-9]{3}|[0-9]{4,})$');
    END IF;
END $$;

ALTER TABLE companies ALTER COLUMN slug SET NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_companies_one_platform_entity
    ON companies (entity_type) WHERE entity_type = 'PLATFORM_ENTITY';

-- ---------------------------------------------------------------- tenant_settings
CREATE TABLE IF NOT EXISTS tenant_settings (
    tenant_id                  UUID PRIMARY KEY REFERENCES companies(id),
    currency                   CHAR(3)      NOT NULL DEFAULT 'KES',
    timezone                   VARCHAR(50)  NOT NULL DEFAULT 'Africa/Nairobi',
    invoice_prefix             VARCHAR(20),
    retention_years            INTEGER,
    status                     VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
                               CHECK (status IN ('ONBOARDING','ACTIVE','SUSPENDED','OFFBOARDING','ARCHIVED')),
    platform_fee_effective_from DATE,
    created_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                 TIMESTAMPTZ  NOT NULL DEFAULT now()
);

INSERT INTO tenant_settings (tenant_id, status)
SELECT c.id, CASE WHEN c.is_active THEN 'ACTIVE' ELSE 'SUSPENDED' END
FROM companies c
ON CONFLICT (tenant_id) DO NOTHING;

-- ---------------------------------------------------------------- tenant_network_blocks
CREATE TABLE IF NOT EXISTS tenant_network_blocks (
    id         BIGSERIAL PRIMARY KEY,
    tenant_id  UUID         NOT NULL REFERENCES companies(id),
    cidr       CIDR         NOT NULL UNIQUE,
    purpose    VARCHAR(30)  NOT NULL DEFAULT 'MANAGEMENT_TUNNEL',
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_tenant_network_blocks_tenant ON tenant_network_blocks (tenant_id);

-- ---------------------------------------------------------------- platform_audit_log
-- Same columns as audit_log, no company: SYSADMIN context switches, tenant creation,
-- rate changes and other platform events.
CREATE TABLE IF NOT EXISTS platform_audit_log (
    idxno              BIGSERIAL PRIMARY KEY,
    username           VARCHAR(255),
    module             VARCHAR(255),
    sub_module         VARCHAR(255),
    action_description TEXT,
    action             VARCHAR(255),
    access_time        TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    access_to          VARCHAR(255),
    station_id         VARCHAR(255),
    legacy_audit_idxno BIGINT UNIQUE          -- set for rows moved from audit_log in R2
);
CREATE INDEX IF NOT EXISTS idx_platform_audit_log_access_time ON platform_audit_log (access_time);

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ibs_app') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON tenant_settings, tenant_network_blocks, platform_audit_log TO ibs_app;
        GRANT USAGE, SELECT ON SEQUENCE tenant_network_blocks_id_seq, platform_audit_log_idxno_seq TO ibs_app;
        GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA app TO ibs_app;
    END IF;
END $$;
