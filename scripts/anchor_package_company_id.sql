-- Backfill net_packages.company_id for existing packages
UPDATE net_packages SET company_id = 'CMP-BDK-001' WHERE company_id IS NULL;

-- Verify no packages are left without company_id
SELECT idxno, package_name, company_id FROM net_packages WHERE company_id IS NULL;