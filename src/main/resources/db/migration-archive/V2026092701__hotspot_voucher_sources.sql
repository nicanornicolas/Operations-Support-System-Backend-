-- Hotspot vouchers now have four sources (voucher_type):
--   PAID          sold stock, minted per router via /finance/voucher-batches (GL at sale)
--   DEMO          free/test stock, no GL
--   MIGRATION     customers moved in from another ISP: no payment trail, no GL
--   COMPENSATION  re-instates a settled M-Pesa purchase that never connected; the
--                 sale was already posted, so no GL — linked via payment_id
-- 'COMPENSATION' does not fit the old VARCHAR(10).

ALTER TABLE hotspot_session ALTER COLUMN voucher_type TYPE VARCHAR(20);

-- Router-minted stock is redeemable only on the router it was minted for.
ALTER TABLE hotspot_session ADD COLUMN IF NOT EXISTS device_locked BOOLEAN NOT NULL DEFAULT FALSE;

-- At most one compensation voucher per settled payment (double-click / retry safe).
CREATE UNIQUE INDEX IF NOT EXISTS uq_hotspot_session_compensation_payment
    ON hotspot_session (payment_id)
    WHERE voucher_type = 'COMPENSATION';
