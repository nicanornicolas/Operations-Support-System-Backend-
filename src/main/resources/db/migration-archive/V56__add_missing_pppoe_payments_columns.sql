-- =============================================================================
-- Migration: V56__add_missing_pppoe_payments_columns.sql
-- Description: Align pppoe_payments schema with the PppoePayment JPA entity.
--
-- Background:
--   - prod runs ddl-auto=none, so Hibernate never reconciles a drifted schema.
--   - There is NO CREATE TABLE for pppoe_payments in any migration (the live
--     table came from an earlier Hibernate-era deployment); its columns only
--     catch up with the PppoePayment entity via migrations like this one.
--   - Fixes the reconciliation crash: legacy-sweep scans pppoe_payments with a
--     derived query selecting every mapped column, so a missing column breaks
--     "Daraja pull failed (HTTP 500)" with
--       ERROR: column pp1_0.account_id does not exist.
--
-- NOTE on account_id TYPE:
--   PppoeAccount.id is a UUID (GenerationType.UUID) and PppoePayment.account is
--   a @ManyToOne joining account_id -> pppoe_accounts(id). account_id MUST be
--   UUID, NOT BIGINT (matching V22 for pppoe_subscriptions.account_id). If a
--   previous manual hotfix already created account_id BIGINT, run instead:
--       ALTER TABLE pppoe_payments ALTER COLUMN account_id TYPE UUID USING account_id::text::uuid;
-- =============================================================================

ALTER TABLE pppoe_payments
    ADD COLUMN IF NOT EXISTS account_id UUID,          -- FK to pppoe_accounts(id) [UUID], NOT bigint
    ADD COLUMN IF NOT EXISTS subscription_id UUID,     -- FK to pppoe_subscriptions(id) [UUID]
    ADD COLUMN IF NOT EXISTS customer_id UUID,         -- matches PppoePayment.customerId (UUID)
    ADD COLUMN IF NOT EXISTS customer_idxno BIGINT,    -- matches PppoePayment.customerIdxno
    ADD COLUMN IF NOT EXISTS checkout_request_id VARCHAR(100),  -- already added by V19; kept idempotent
    ADD COLUMN IF NOT EXISTS is_active BOOLEAN DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP;

-- Performance indexes for daily reconciliation sweeps
CREATE INDEX IF NOT EXISTS idx_pppoe_payments_account_id ON pppoe_payments(account_id);
CREATE INDEX IF NOT EXISTS idx_pppoe_payments_reconciliation ON pppoe_payments(status, created_at);