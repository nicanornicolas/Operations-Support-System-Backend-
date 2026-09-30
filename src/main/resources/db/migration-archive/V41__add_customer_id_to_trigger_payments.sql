-- Add customerId UUID column to trigger_payments table
ALTER TABLE trigger_payments 
    ADD COLUMN IF NOT EXISTS customer_id UUID;

CREATE INDEX IF NOT EXISTS idx_trigger_payments_customer_date 
    ON trigger_payments(customer_id, datecreated);
