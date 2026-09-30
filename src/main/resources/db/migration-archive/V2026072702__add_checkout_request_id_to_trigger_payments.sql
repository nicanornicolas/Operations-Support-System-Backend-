ALTER TABLE triger_payments
    ADD COLUMN IF NOT EXISTS checkout_request_id VARCHAR(100);

CREATE UNIQUE INDEX IF NOT EXISTS uq_triger_payments_checkout_request_id
    ON triger_payments (checkout_request_id)
    WHERE checkout_request_id IS NOT NULL;
