-- Convert account_postings.company_id from UUID to VARCHAR(50)
-- and transform existing UUID values to human-readable company codes

-- Step 1: Drop v_account_balance view (depends on company_id column)
DROP VIEW IF EXISTS v_account_balance;

-- Step 2: Convert column type from UUID to VARCHAR(50)
ALTER TABLE account_postings 
    ALTER COLUMN company_id TYPE VARCHAR(50) USING company_id::VARCHAR(50);

-- Step 3: Transform existing UUID strings to company codes
-- Only update rows where company_id is not NULL to avoid issues with unassigned rows
UPDATE account_postings ap 
SET company_id = c.code 
FROM companies c 
WHERE ap.company_id IS NOT NULL 
  AND ap.company_id = c.id::VARCHAR(50);

-- Step 4: Recreate v_account_balance view (company_id is now VARCHAR)
CREATE VIEW v_account_balance AS
SELECT
    company_id,
    account_code,
    SUM(amount) AS balance,
    COUNT(*) AS posting_count
FROM account_postings
GROUP BY company_id, account_code;

-- Step 5: Rebuild index with VARCHAR company_id
DROP INDEX IF EXISTS idx_postings_analytics;
CREATE INDEX idx_postings_analytics 
    ON account_postings(company_id, station_id, router_id, investor_id);
