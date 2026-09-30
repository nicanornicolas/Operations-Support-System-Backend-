-- Add company_id column to net_packages for multi-tenant package isolation
ALTER TABLE net_packages ADD COLUMN company_id VARCHAR(50);

-- Create index for company-based package queries
CREATE INDEX idx_net_packages_company_id ON net_packages(company_id);

-- Backfill: Set default company for existing packages
-- Using CMP-BDK-001 (Bedak) as the legacy default
UPDATE net_packages SET company_id = 'CMP-BDK-001' WHERE company_id IS NULL;