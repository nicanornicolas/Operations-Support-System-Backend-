-- Flyway Migration V11: Add indexes for checkout_request_id columns for O(1) callback lookups

-- Index for trigger_payments table (corrected table name)
CREATE INDEX IF NOT EXISTS idx_trigger_payments_checkout_request_id ON trigger_payments(checkout_request_id);

-- Index for pppoe_payments table
CREATE INDEX IF NOT EXISTS idx_ppoe_payments_checkout_request_id ON pppoe_payments(checkout_request_id);
