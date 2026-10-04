-- TV payment safety follow-ups (review of V2026092610/11). Idempotent.
--
-- trigger_payments.idempotency_body_hash: SHA-256 of the canonical TV initiate body
--   bound to idempotency_key, so the durable backstop compares the whole body
--   (owner phone and customerId included), not only a few fields.
-- orphaned_mpesa_callbacks payer_phone / amount / mpesa_receipt: evidence the
--   TvOrphanCallbackMatcher needs to link a callback to a TV payment whose STK
--   outcome was unknown (no checkout id). match_state: NULL unmatched,
--   AUTO_LINKED, AMBIGUOUS (support). matched_payment_id: the linked payment.

ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS idempotency_body_hash varchar(64);

CREATE TABLE IF NOT EXISTS orphaned_mpesa_callbacks (
    id                  bigserial PRIMARY KEY,
    checkout_request_id varchar(100) NOT NULL UNIQUE,
    result_code         integer,
    result_desc         varchar(500),
    received_at         timestamp without time zone NOT NULL
);

ALTER TABLE orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS payer_phone varchar(20);
ALTER TABLE orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS amount numeric(19,2);
ALTER TABLE orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS mpesa_receipt varchar(100);
ALTER TABLE orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS match_state varchar(20);
ALTER TABLE orphaned_mpesa_callbacks ADD COLUMN IF NOT EXISTS matched_payment_id uuid;

CREATE INDEX IF NOT EXISTS idx_orphaned_mpesa_callbacks_unmatched
    ON orphaned_mpesa_callbacks (payer_phone, received_at)
    WHERE match_state IS NULL AND result_code = 0;

-- Outstanding-payment caps (per MAC / per payer) and the orphan matcher scan.
CREATE INDEX IF NOT EXISTS idx_trigger_payments_open_by_mac
    ON trigger_payments (mac_address, datecreated)
    WHERE issuccessfull IS NOT TRUE;
CREATE INDEX IF NOT EXISTS idx_trigger_payments_initiation_unknown
    ON trigger_payments (datecreated)
    WHERE status = 'INITIATION_UNKNOWN' AND checkout_request_id IS NULL;
