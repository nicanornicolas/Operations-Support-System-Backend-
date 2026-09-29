-- Migration V55: Final fixes for finance module
-- This migration handles any remaining column type fixes

-- Ensure trigger_payments table has correct column types
-- (V53 should have already added these columns)

-- Verify account_postings has correct indexes
CREATE INDEX IF NOT EXISTS idx_account_postings_company_id ON account_postings(company_id);
CREATE INDEX IF NOT EXISTS idx_account_postings_station_id ON account_postings(station_id);
CREATE INDEX IF NOT EXISTS idx_account_postings_router_id ON account_postings(router_id);
CREATE INDEX IF NOT EXISTS idx_account_postings_customer_id ON account_postings(customer_id);
CREATE INDEX IF NOT EXISTS idx_account_postings_service_type ON account_postings(service_type);
