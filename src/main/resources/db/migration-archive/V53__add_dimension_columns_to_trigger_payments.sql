-- =============================================================================
-- Migration: V53__add_dimension_columns_to_trigger_payments.sql
-- Description: Adds dimension columns to trigger_payments table for financial reporting.
-- =============================================================================

-- Step 1: Add dimension columns to trigger_payments
ALTER TABLE trigger_payments 
    ADD COLUMN IF NOT EXISTS company_id VARCHAR(50),
    ADD COLUMN IF NOT EXISTS station_id BIGINT,
    ADD COLUMN IF NOT EXISTS router_id BIGINT,
    ADD COLUMN IF NOT EXISTS customer_id UUID;

-- Step 2: Backfill from 'users' table where possible (matching on customer_id UUID or username)
UPDATE trigger_payments tp
SET company_id = u.company_id,
    station_id = CASE 
        WHEN u.station_id ~ '^[0-9]+$' THEN u.station_id::BIGINT 
        ELSE NULL 
    END
FROM users u
WHERE (tp.customer_id = u.customer_id OR tp.customer_number = u.username)
  AND tp.company_id IS NULL;

-- Step 3: Default fallback for any remaining historical payments
UPDATE trigger_payments 
SET company_id = 'CMP-BSM-001' 
WHERE company_id IS NULL;

-- Step 4: Create performance indexes for dimension queries
CREATE INDEX IF NOT EXISTS idx_trigger_payments_company_id ON trigger_payments(company_id);
CREATE INDEX IF NOT EXISTS idx_trigger_payments_station_id ON trigger_payments(station_id);
CREATE INDEX IF NOT EXISTS idx_trigger_payments_router_id ON trigger_payments(router_id);