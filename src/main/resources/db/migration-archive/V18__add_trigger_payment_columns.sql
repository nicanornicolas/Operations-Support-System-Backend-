-- V18: Update trigger_payments to use UUID ID for consistency
-- Ported from reference repo V13

-- Add id column as UUID if it doesn't exist
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS id UUID DEFAULT gen_random_uuid();
UPDATE trigger_payments SET id = gen_random_uuid() WHERE id IS NULL;

-- Add payment tracking columns if they don't exist
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS checkout_request_id VARCHAR(100);
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS mpesa_receipt VARCHAR(100);
ALTER TABLE trigger_payments ADD COLUMN IF NOT EXISTS status VARCHAR(50) DEFAULT 'PENDING';

CREATE INDEX IF NOT EXISTS idx_trigger_payments_checkout_request_id ON trigger_payments(checkout_request_id);
CREATE INDEX IF NOT EXISTS idx_trigger_payments_mpesa_receipt ON trigger_payments(mpesa_receipt);