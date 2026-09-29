-- =============================================================================
-- Migration: V61__add_tenant_branding_to_companies.sql
-- Description: Companies are the single tenant identity (Company = Tenant).
--   This migration evolves the existing `companies` table with the subdomain,
--   custom-domain and brand columns that power the Track 2 tenant engine.
--   NO parallel `tenants` table (avoids dual-model drift with `companies`).
--
--   Case-insensitive uniqueness is enforced at the engine level via functional
--   indexes on LOWER(...) so `adrinold` and `Adrinold` can never coexist and
--   break findBySubdomainIgnoreCase / findByCustomDomainIgnoreCase.
-- =============================================================================

ALTER TABLE companies
  ADD COLUMN IF NOT EXISTS subdomain VARCHAR(50),
  ADD COLUMN IF NOT EXISTS custom_domain VARCHAR(120),
  ADD COLUMN IF NOT EXISTS custom_domain_verified BOOLEAN DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS primary_color VARCHAR(10) DEFAULT '#f59e0b',
  ADD COLUMN IF NOT EXISTS secondary_color VARCHAR(10) DEFAULT '#18181b',
  ADD COLUMN IF NOT EXISTS logo_url TEXT,
  ADD COLUMN IF NOT EXISTS support_phone VARCHAR(30),
  ADD COLUMN IF NOT EXISTS support_email VARCHAR(100);

CREATE UNIQUE INDEX IF NOT EXISTS idx_companies_subdomain_lower
  ON companies (LOWER(subdomain)) WHERE subdomain IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS idx_companies_custom_domain_lower
  ON companies (LOWER(custom_domain)) WHERE custom_domain IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_companies_subdomain ON companies(subdomain);
CREATE INDEX IF NOT EXISTS idx_companies_custom_domain ON companies(custom_domain);

-- Backfill the three operating tenants. Existing rows (already created by the
-- CompanyPaymentAccountSeeder / API) keep identity; only the new tenant/brand
-- columns are populated. Idempotent: only fills rows that have no subdomain yet.
UPDATE companies SET
    subdomain            = 'adrinold',
    primary_color        = '#f59e0b',
    secondary_color      = '#18181b',
    support_phone        = '0726837210'
WHERE code = 'CMP-ADR-001' AND subdomain IS NULL;

UPDATE companies SET
    subdomain            = 'beedak',
    primary_color        = '#10b981',
    secondary_color      = '#18181b',
    support_phone        = '0790721501'
WHERE code = 'CMP-BDK-001' AND subdomain IS NULL;

UPDATE companies SET
    subdomain            = 'beesmart',
    primary_color        = '#3b82f6',
    secondary_color      = '#18181b',
    support_phone        = '0704814593'
WHERE code = 'CMP-BSM-001' AND subdomain IS NULL;