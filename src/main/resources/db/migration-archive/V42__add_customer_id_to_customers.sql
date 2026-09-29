-- Add customerId UUID column to customers table
-- This is the canonical UUID identity for all subscriber services

ALTER TABLE customers 
    ADD COLUMN IF NOT EXISTS customer_id UUID DEFAULT gen_random_uuid();

CREATE UNIQUE INDEX IF NOT EXISTS uq_customers_customer_id 
    ON customers(customer_id);

-- Populate customer_id for existing records that don't have it
UPDATE customers 
SET customer_id = gen_random_uuid() 
WHERE customer_id IS NULL;

-- Make customer_id NOT NULL after populating
ALTER TABLE customers 
    ALTER COLUMN customer_id SET NOT NULL;
