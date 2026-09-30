-- =============================================================================
-- V37: Fix account_postings missing dimension columns and indexes
-- =============================================================================

-- 1. Backfill Flyway schema history for V26 so it is not re-attempted
INSERT INTO flyway_schema_history (
    installed_rank, version, description, type, script, checksum,
    installed_by, installed_on, execution_time, success
)
SELECT
    26, '26', 'create dimensional ledger', 'SQL',
    'V26__create_dimensional_ledger.sql', NULL,
    current_user, now(), 0, true
WHERE NOT EXISTS (
    SELECT 1 FROM flyway_schema_history WHERE version = '26'
);

-- 2. Add missing dimension columns to account_postings (all nullable to match V29 + JPA entity)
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

-- 3. Add pppoe_package_id (from V30, may also be missing)
ALTER TABLE account_postings
    ADD COLUMN IF NOT EXISTS pppoe_package_id UUID REFERENCES pppoe_packages(id);

-- 4. Create missing indexes (idempotent)
CREATE INDEX IF NOT EXISTS idx_postings_analytics
    ON account_postings(company_id, station_id, router_id, investor_id);
CREATE INDEX IF NOT EXISTS idx_postings_account_time
    ON account_postings(account_code, occurred_at);
CREATE INDEX IF NOT EXISTS idx_postings_customer
    ON account_postings(customer_id, occurred_at);

-- 5. Recreate the v_account_balance view (CREATE OR REPLACE is idempotent)
CREATE OR REPLACE VIEW v_account_balance AS
SELECT
    company_id,
    account_code,
    SUM(amount) AS balance,
    COUNT(*) AS posting_count
FROM account_postings
GROUP BY company_id, account_code;
