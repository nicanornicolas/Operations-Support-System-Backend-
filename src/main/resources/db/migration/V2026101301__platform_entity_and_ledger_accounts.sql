-- =============================================================================
-- The platform's own books (blueprint 16.1, 16.2; owner decision 2026-10-12).
-- Additive and safe to run more than once.
--
-- 1. Two ledger accounts that only the platform uses, marked so that a company's chart of
--    accounts never lists them:
--      1250 System Fee Receivable   what companies owe the platform
--      4700 System Fee Income       what the platform has earned
-- 2. The platform entity: one row in companies of type PLATFORM_ENTITY (the database already
--    allows at most one). It is not an internet provider: it has no routers, customers or
--    investors. Its ledger is the ordinary ledger filed under this row, so row security
--    keeps it apart from every company's books. Created only when there is none, so an
--    installation that already has one keeps it; the name can be changed afterwards.
-- =============================================================================

ALTER TABLE chart_of_accounts ADD COLUMN IF NOT EXISTS platform_only boolean NOT NULL DEFAULT false;

INSERT INTO chart_of_accounts (code, name, type, parent_code, is_active, platform_only)
VALUES ('1250', 'System Fee Receivable', 'ASSET', '1000', true, true),
       ('4700', 'System Fee Income', 'INCOME', '4000', true, true)
ON CONFLICT (code) DO UPDATE SET platform_only = true;

INSERT INTO companies (code, name, alias, is_active, created_at, entity_type)
SELECT 'CMP-PLT-001', 'Platform', 'PLATFORM', true, now(), 'PLATFORM_ENTITY'
WHERE NOT EXISTS (SELECT 1 FROM companies WHERE entity_type = 'PLATFORM_ENTITY');
