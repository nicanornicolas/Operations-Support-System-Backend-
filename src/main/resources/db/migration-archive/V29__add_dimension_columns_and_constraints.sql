-- =============================================================================
-- V29: Add 10 financial dimension columns to account_postings and unique constraints
-- =============================================================================

-- =============================================================================
-- Part 1: Add 10 financial dimension columns to account_postings (nullable initially)
-- =============================================================================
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

-- Indexes for analytical queries
CREATE INDEX IF NOT EXISTS idx_postings_analytics
    ON account_postings(company_id, station_id, router_id, investor_id);
CREATE INDEX IF NOT EXISTS idx_postings_account_time
    ON account_postings(account_code, occurred_at);
CREATE INDEX IF NOT EXISTS idx_postings_customer
    ON account_postings(customer_id, occurred_at);

-- =============================================================================
-- Part 2: Add UNIQUE constraint on receipt_number for idempotency
-- =============================================================================
CREATE UNIQUE INDEX IF NOT EXISTS idx_gateway_events_receipt_unique
    ON payment_gateway_events(receipt_number)
    WHERE receipt_number IS NOT NULL;
