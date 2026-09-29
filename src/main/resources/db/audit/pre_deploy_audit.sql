-- =============================================================================
-- Pre-deploy audit. READ-ONLY: SELECT statements only. Run against the target
-- database before applying migrations; every query must return zero rows (or
-- the noted expected result) or the matching migration will fail / hide data.
--
--   psql -h <host> -U <user> -d <db> -X -f src/main/resources/db/audit/pre_deploy_audit.sql
--
-- Sections are independent; add new sections below, never edit old ones.
-- =============================================================================

-- -----------------------------------------------------------------------------
-- Equipment (V2026092631__asset_item_data_quality_and_audit.sql)
-- Asset tags / serials that collide case-insensitively after trimming. The
-- migration aborts while any row is returned. Fix by renaming one side, e.g.
--   UPDATE asset_item SET asset_tag = asset_tag || '-2' WHERE asset_id = <id>;
-- (only when asset_item exists; errors "relation does not exist" otherwise,
-- which means there is nothing to audit)
-- -----------------------------------------------------------------------------
SELECT 'asset_tag' AS field, lower(btrim(asset_tag)) AS normalized_value,
       array_agg(asset_id ORDER BY asset_id) AS asset_ids, array_agg(asset_tag) AS raw_values
  FROM asset_item
 GROUP BY lower(btrim(asset_tag))
HAVING COUNT(*) > 1
UNION ALL
SELECT 'serial_number', lower(btrim(serial_number)),
       array_agg(asset_id ORDER BY asset_id), array_agg(serial_number)
  FROM asset_item
 WHERE serial_number IS NOT NULL AND btrim(serial_number) <> ''
 GROUP BY lower(btrim(serial_number))
HAVING COUNT(*) > 1;

-- -----------------------------------------------------------------------------
-- IP pools (V2026092632__network_ip_pool_table_and_company.sql)
-- Pools whose owner cannot be derived (no company_id, no linked device with a
-- company). After V32 these are visible ONLY to an unscoped SYSADMIN. Assign
-- each one an owner, e.g.
--   UPDATE network_ip_pool SET company_id = '<COMPANY_CODE>' WHERE pool_id IN (...);
-- -----------------------------------------------------------------------------
SELECT p.pool_id, p.pool_name, p.subnet, p.service_type, p.network_device_id
  FROM network_ip_pool p
  LEFT JOIN network_device nd ON nd.id = p.network_device_id
 WHERE nd.company_id IS NULL   -- pre-V32 form: network_ip_pool.company_id does not exist yet
 ORDER BY p.pool_id;
-- After V32, the equivalent check is:
--   SELECT pool_id, pool_name FROM network_ip_pool p LEFT JOIN network_device nd ON nd.id = p.network_device_id
--    WHERE COALESCE(p.company_id, nd.company_id) IS NULL;
