-- =============================================================================
-- Refunds name the payment they reverse, its service and its router.
--
-- Before: a refund recorded only the customer, the company and an amount. Nothing wrote
-- refunds, nothing posted them to the ledger, and an investor's hotspot income could not
-- be reduced by a refund because the refund did not say which service or router it was for.
-- After: a refund is raised against one payment and copies that payment's service and
-- router; processing it posts a reversing entry to the ledger (application code).
--
-- A hotspot buyer is often not a registered customer, so customer_id becomes optional.
-- The table is empty on production (checked 2026-10-09). Additive and idempotent.
-- =============================================================================

ALTER TABLE refunds ALTER COLUMN customer_id DROP NOT NULL;

ALTER TABLE refunds
    ADD COLUMN IF NOT EXISTS payment_type   varchar(20),
    ADD COLUMN IF NOT EXISTS payment_id     uuid,
    ADD COLUMN IF NOT EXISTS service_type   varchar(20),
    ADD COLUMN IF NOT EXISTS router_id      bigint,
    ADD COLUMN IF NOT EXISTS customer_idxno bigint,
    ADD COLUMN IF NOT EXISTS requested_by   varchar(100),
    ADD COLUMN IF NOT EXISTS processed_by   varchar(100);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_refunds_payment_type') THEN
        ALTER TABLE refunds ADD CONSTRAINT chk_refunds_payment_type
            CHECK (payment_type IS NULL OR payment_type IN ('HOTSPOT', 'PPPOE'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_refunds_service_type') THEN
        ALTER TABLE refunds ADD CONSTRAINT chk_refunds_service_type
            CHECK (service_type IS NULL OR service_type IN ('HOTSPOT', 'TV', 'PPPOE'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_refunds_amount_positive') THEN
        ALTER TABLE refunds ADD CONSTRAINT chk_refunds_amount_positive CHECK (amount > 0);
    END IF;
    -- a refund raised from now on always names its payment
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_refunds_names_payment') THEN
        ALTER TABLE refunds ADD CONSTRAINT chk_refunds_names_payment
            CHECK ((payment_type IS NULL) = (payment_id IS NULL));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_refunds_payment ON refunds (payment_type, payment_id);
