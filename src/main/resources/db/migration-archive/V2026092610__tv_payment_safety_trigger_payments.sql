-- TV payment safety (BACKEND_API_CONCERNS #15, #16 and the TV provisioning fix).
-- Idempotent: safe on databases where trigger_payments was created or altered by hand.
--
-- settled_at            moment the money was confirmed; written once, never moved.
--                       Rows settled before this migration keep NULL (not backfilled:
--                       the true settlement moment is unknown).
-- provisioned_at        moment THIS payment's TV entitlement was granted.
-- provisioning_attempts cumulative attempts (settlement listener + retry sweeps).
-- customer_idxno        customers.idxno that owns the entitlement (resolved at initiation).
-- verify_phone          normalized verification phone (entitlement owner); customer_number
--                       remains the M-Pesa payer phone.
-- tv_entitlement_id     service_entitlements.id granted or extended by this payment.

ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS settled_at timestamp without time zone;
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS provisioned_at timestamp without time zone;
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS provisioning_attempts integer DEFAULT 0;
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS provisioning_last_attempt_at timestamp without time zone;
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS provisioning_last_error varchar(500);
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS customer_idxno bigint;
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS verify_phone varchar(20);
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS tv_entitlement_id uuid;
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS idempotency_key varchar(120);

-- One payment per scoped idempotency key ("tv1:" + sha256(scope, endpoint, key)).
-- This is the durable backstop that makes a second STK push for one key impossible,
-- even after api_idempotency_cache retention expires.
CREATE UNIQUE INDEX IF NOT EXISTS uq_trigger_payments_idempotency
    ON trigger_payments (idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- Retry sweep: settled payments still waiting for their TV entitlement.
CREATE INDEX IF NOT EXISTS idx_trigger_payments_awaiting_provisioning
    ON trigger_payments (settled_at)
    WHERE issuccessfull = TRUE AND provisioned_at IS NULL;
