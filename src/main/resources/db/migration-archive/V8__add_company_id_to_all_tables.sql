-- V8: add company_id to all tables that need it
-- Based on entity analysis and existing database tables

-- Tickets table
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);

-- User tables (check actual table names)
-- The 'users' table might be mapped from User entity
ALTER TABLE users ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);

-- Customer tables
ALTER TABLE customers ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
ALTER TABLE pppoe_accounts ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
ALTER TABLE subscribers ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);

-- Audit log
ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);