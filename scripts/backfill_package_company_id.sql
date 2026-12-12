-- Backfill NULL company_id in net_packages to default Bedak company
-- Run after deploy if any packages have NULL company_id

UPDATE net_packages 
SET company_id = 'CMP-BDK-001' 
WHERE company_id IS NULL;

-- Verify
SELECT idxno, package_name, company_id 
FROM net_packages 
WHERE company_id IS NULL;