-- Create multi-tenant company and payment account tables

-- Companies table
CREATE TABLE IF NOT EXISTS companies (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code VARCHAR(50) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    alias VARCHAR(30) NOT NULL,
    contact_email VARCHAR(100),
    contact_phone VARCHAR(30),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE
);

-- Payment accounts table
CREATE TABLE IF NOT EXISTS payment_accounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id UUID NOT NULL REFERENCES companies(id),
    provider VARCHAR(30) NOT NULL,
    account_type VARCHAR(30) NOT NULL,
    short_code VARCHAR(50) NOT NULL,
    account_reference VARCHAR(100),
    encrypted_consumer_key VARCHAR(512),
    encrypted_consumer_secret VARCHAR(512),
    encrypted_passkey VARCHAR(512),
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE
);

-- Indexes
CREATE INDEX IF NOT EXISTS idx_companies_code ON companies(code);
CREATE INDEX IF NOT EXISTS idx_companies_alias ON companies(alias);
CREATE INDEX IF NOT EXISTS idx_payment_accounts_company_id ON payment_accounts(company_id);
CREATE INDEX IF NOT EXISTS idx_payment_accounts_short_code ON payment_accounts(short_code);
CREATE INDEX IF NOT EXISTS idx_payment_accounts_company_active 
    ON payment_accounts(company_id, is_active) 
    WHERE is_active = TRUE;

-- Add unique constraint for short_code per provider (optional, uncomment if needed)
-- CREATE UNIQUE INDEX IF NOT EXISTS idx_payment_accounts_provider_short_code 
--     ON payment_accounts(provider, short_code);
