-- =============================================================================
-- V63__financial_core_and_ledgers.sql
--
-- Track 4 (Financial Core & Unified Ledgers):
--   1. Expenses — additive metadata columns (V38 table is untouched otherwise)
--   2. PPPoE package price (invoice amount source; nullable = not billable yet)
--   3. Invoices ledger (pro-forma; scalar company_id; document-only, no AR GL)
--   4. Voucher batches ledger (UUID PK so the row can act as account_postings.source_id)
-- =============================================================================

-- 1. Expenses — additive only
ALTER TABLE expenses ADD COLUMN IF NOT EXISTS expense_number      VARCHAR(50) UNIQUE;
ALTER TABLE expenses ADD COLUMN IF NOT EXISTS vendor_name         VARCHAR(100);
ALTER TABLE expenses ADD COLUMN IF NOT EXISTS reference_number    VARCHAR(100);
ALTER TABLE expenses ADD COLUMN IF NOT EXISTS recorded_by_username VARCHAR(100);
CREATE INDEX IF NOT EXISTS idx_expenses_vendor ON expenses(vendor_name);

-- 2. PPPoE package price (nullable = package not billable yet)
ALTER TABLE pppoe_packages ADD COLUMN IF NOT EXISTS price NUMERIC(19,2);

-- 3. Invoices ledger (pro-forma; scalar company_id; document-only, no AR GL postings)
CREATE TABLE IF NOT EXISTS invoices (
    id                  BIGSERIAL PRIMARY KEY,
    invoice_number      VARCHAR(50) UNIQUE NOT NULL,
    company_id          VARCHAR(50) NOT NULL,
    customer_id         UUID NOT NULL,
    customer_idxno      BIGINT,
    subscription_id     UUID,
    package_id          UUID,
    package_name        VARCHAR(100) NOT NULL,
    amount              NUMERIC(19,2) NOT NULL,
    tax_amount          NUMERIC(19,2) DEFAULT 0.00,
    status              VARCHAR(30) NOT NULL DEFAULT 'UNPAID', -- UNPAID | PAID | OVERDUE | CANCELLED
    due_date            DATE NOT NULL,
    paid_at             TIMESTAMP WITH TIME ZONE,
    payment_reference   VARCHAR(100),
    created_by_username VARCHAR(100),
    created_at          TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_invoices_company_status ON invoices(company_id, status);
CREATE INDEX IF NOT EXISTS idx_invoices_due_date       ON invoices(due_date);
CREATE INDEX IF NOT EXISTS idx_invoices_customer       ON invoices(customer_id);

-- 4. Voucher batches ledger (UUID PK so the row can act as account_postings.source_id)
CREATE TABLE IF NOT EXISTS voucher_batches (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    batch_number        VARCHAR(50) UNIQUE NOT NULL,
    company_id          VARCHAR(50) NOT NULL,
    package_id          BIGINT NOT NULL,
    package_name        VARCHAR(100) NOT NULL,
    quantity            INT NOT NULL,
    unit_price          NUMERIC(19,2) NOT NULL,
    total_value         NUMERIC(19,2) NOT NULL,
    code_prefix         VARCHAR(10),
    code_length         INT DEFAULT 8,
    channel             VARCHAR(20) NOT NULL DEFAULT 'CASH', -- CASH | BANK_TRANSFER
    status              VARCHAR(30) DEFAULT 'ACTIVE',         -- ACTIVE | EXHAUSTED | ARCHIVED
    created_by_username VARCHAR(100) NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_voucher_batches_company ON voucher_batches(company_id);