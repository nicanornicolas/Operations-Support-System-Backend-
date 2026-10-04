-- BACKEND_API_CONCERNS #12: voucher batch ledger linkage + idempotent generation.
-- Idempotent DDL: safe to run twice.

-- 1. Link a finance ledger row (voucher_batches) to the hotspot_session rows it
--    minted. session_batch_id = hotspot_session.voucher_batch_id of those rows.
--    Legacy rows minted before this migration keep NULL (no reliable backfill:
--    the two ids were generated independently).
ALTER TABLE voucher_batches ADD COLUMN IF NOT EXISTS session_batch_id VARCHAR(50);
ALTER TABLE voucher_batches ADD COLUMN IF NOT EXISTS station_id VARCHAR(50);
CREATE INDEX IF NOT EXISTS idx_voucher_batches_session_batch_id
    ON voucher_batches (session_batch_id);

-- Batch lookups (print, export, redemption counts) filter on this column.
CREATE INDEX IF NOT EXISTS idx_hotspot_session_voucher_batch_id
    ON hotspot_session (voucher_batch_id);

-- 2. Idempotency-Key ledger for POST /api/v1/hotspot/vouchers/create and
--    POST /api/v1/finance/voucher-batches. One row per (tenant, endpoint, key).
--    The unique constraint is what makes two concurrent retries mint once: the
--    second insert blocks on the first transaction and then fails.
CREATE TABLE IF NOT EXISTS voucher_idempotency_keys (
    id               BIGSERIAL PRIMARY KEY,
    company_id       VARCHAR(50)  NOT NULL,
    endpoint         VARCHAR(40)  NOT NULL,
    idempotency_key  VARCHAR(128) NOT NULL,
    request_hash     VARCHAR(64)  NOT NULL,
    session_batch_id VARCHAR(50),
    finance_batch_id UUID,
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_voucher_idempotency_keys UNIQUE (company_id, endpoint, idempotency_key)
);
