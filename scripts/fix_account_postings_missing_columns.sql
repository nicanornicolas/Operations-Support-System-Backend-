-- =============================================================================
-- Fix account_postings: add missing dimension columns, indexes, and view
-- Safe to run multiple times (all statements are idempotent)
-- =============================================================================

-- Add missing dimension columns (nullable to match V29 + JPA entity)
ALTER TABLE account_postings
    ADD COLUMN IF NOT EXISTS company_id UUID,
    ADD COLUMN IF NOT EXISTS region_id BIGINT,
    ADD COLUMN IF NOT EXISTS location_id BIGINT,
    ADD COLUMN IF NOT EXISTS station_id BIGINT,
    ADD COLUMN IF NOT EXISTS router_id BIGINT,
    ADD COLUMN IF NOT EXISTS investor_id UUID,
    ADD COLUMN IF NOT EXISTS service_type VARCHAR(20) DEFAULT 'GENERIC',
    ADD COLUMN IF NOT EXISTS package_id BIGINT,
    ADD COLUMN IF NOT EXISTS customer_id BIGINT,
    ADD COLUMN IF NOT EXISTS transaction_id UUID;

-- Add pppoe_package_id (from V30, may also be missing)
ALTER TABLE account_postings
    ADD COLUMN IF NOT EXISTS pppoe_package_id UUID REFERENCES pppoe_packages(id);

-- Create missing indexes (idempotent)
CREATE INDEX IF NOT EXISTS idx_postings_analytics
    ON account_postings(company_id, station_id, router_id, investor_id);
CREATE INDEX IF NOT EXISTS idx_postings_account_time
    ON account_postings(account_code, occurred_at);
CREATE INDEX IF NOT EXISTS idx_postings_customer
    ON account_postings(customer_id, occurred_at);

-- Recreate the v_account_balance view (must DROP first because column names changed)
DROP VIEW IF EXISTS v_account_balance;
CREATE VIEW v_account_balance AS
SELECT
    company_id,
    account_code,
    SUM(amount) AS balance,
    COUNT(*) AS posting_count
FROM account_postings
GROUP BY company_id, account_code;
