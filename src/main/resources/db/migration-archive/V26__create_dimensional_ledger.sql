-- =============================================================================
-- Migration: V26__create_dimensional_ledger.sql
-- Description: Creates chart_of_accounts, account_postings (core columns only),
--              then adds 10 financial dimension columns idempotently, and the
--              v_account_balance SQL view.
-- Author: Network Software Architect
-- =============================================================================

-- Ensure pgcrypto extension is enabled for gen_random_uuid()
CREATE EXTENSION IF NOT EXISTS "pgcrypto";

-- 1. Chart of Accounts Table
CREATE TABLE IF NOT EXISTS chart_of_accounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code VARCHAR(40) UNIQUE NOT NULL, -- e.g., '1110', '4100', 'M_PESA_RECEIVABLE'
    name VARCHAR(120) NOT NULL,
    type VARCHAR(20) NOT NULL,       -- ASSET | LIABILITY | EQUITY | INCOME | EXPENSE
    parent_code VARCHAR(40) REFERENCES chart_of_accounts(code),
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_coa_type CHECK (type IN ('ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'EXPENSE'))
);

-- 2. Dimensional General Ledger Postings Table
CREATE TABLE IF NOT EXISTS account_postings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    account_code VARCHAR(40) NOT NULL REFERENCES chart_of_accounts(code),
    source_type VARCHAR(40) NOT NULL,
    source_id UUID NOT NULL,
    amount NUMERIC(19,2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'KES',
    occurred_at TIMESTAMP NOT NULL,
    memo TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Add dimension columns idempotently (nullable to match V29 and JPA entity)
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

-- Idempotency Guard: Prevents double-posting for the exact same source transaction & account
CREATE UNIQUE INDEX IF NOT EXISTS uq_account_postings_source 
    ON account_postings(source_type, source_id, account_code);

-- High-Performance Dimensional Indexes
CREATE INDEX IF NOT EXISTS idx_postings_analytics 
    ON account_postings(company_id, station_id, router_id, investor_id);

CREATE INDEX IF NOT EXISTS idx_postings_account_time 
    ON account_postings(account_code, occurred_at);

CREATE INDEX IF NOT EXISTS idx_postings_customer 
    ON account_postings(customer_id, occurred_at);

-- 3. Authoritative Account Balance SQL View
CREATE OR REPLACE VIEW v_account_balance AS
SELECT
    company_id,
    account_code,
    SUM(amount) AS balance,
    COUNT(*) AS posting_count
FROM account_postings
GROUP BY company_id, account_code;
