-- R1 verification — READ-ONLY. Run in pgAdmin against production after the R1 deploy.
-- Rows 1-9 should say PASS. Row 3 (open quarantine) may show new rows production gained
-- after the 2026-09-26 copy: review them with scripts/db/r1_quarantine_review.sql.

WITH checks(n, check_name, expected, actual) AS (
  SELECT 1, 'history: 2026093001..06 applied successfully', '6',
         (SELECT count(*)::text FROM flyway_schema_history
           WHERE version IN ('2026093001','2026093002','2026093003','2026093004','2026093005','2026093006') AND success)
  UNION ALL SELECT 2, 'history: failed migrations', '0',
         (SELECT count(*)::text FROM flyway_schema_history WHERE NOT success)
  UNION ALL SELECT 3, 'quarantine: open rows', '0',
         (SELECT count(*)::text FROM _tenant_quarantine WHERE status = 'OPEN')
  UNION ALL SELECT 4, 'tables still holding rows without a company (excl. planned exceptions)', '0',
         (SELECT count(*)::text FROM (SELECT c.relname::text AS table_name,
                 (xpath('/row/n/text()', query_to_xml(format('SELECT count(*) AS n FROM public.%I WHERE tenant_id IS NULL', c.relname), false, true, '')))[1]::text::bigint AS without_tenant
            FROM pg_class c
            JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
            JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped
           WHERE c.relkind = 'r') b
           WHERE b.without_tenant > 0 AND b.table_name NOT IN ('audit_log', 'users', 'pppoe_packages'))
  UNION ALL SELECT 5, 'users without a company are only retired accounts or investors', '0',
         (SELECT count(*)::text FROM users
           WHERE tenant_id IS NULL AND deleted_at IS NULL AND role_key IS DISTINCT FROM 'INVESTOR'
             AND (isactive IS NOT FALSE OR can_login IS NOT FALSE))
  UNION ALL SELECT 6, 'every company has a slug and a tenant_settings row', 'true',
         (SELECT (count(*) = count(c.slug) AND count(*) = count(ts.tenant_id))::text
            FROM companies c LEFT JOIN tenant_settings ts ON ts.tenant_id = c.id)
  UNION ALL SELECT 7, 'sync triggers installed (code + uuid tables)', '34',
         (SELECT count(*)::text FROM pg_trigger WHERE tgname = 'trg_sync_tenant' AND NOT tgisinternal)
  UNION ALL SELECT 8, 'hotspot sessions whose company differs from their device', '0',
         (SELECT count(*)::text FROM hotspot_session hs JOIN network_device d ON d.id = hs.device_id
           WHERE hs.tenant_id IS DISTINCT FROM d.tenant_id)
  UNION ALL SELECT 9, 'Bedak history kept on retired device RTR-BDK-A-RETIRED', 'true',
         (SELECT (count(*) > 0)::text FROM network_device WHERE name = 'RTR-BDK-A-RETIRED' AND active = false)
)
SELECT n, check_name, expected, actual,
       CASE WHEN actual IS NOT DISTINCT FROM expected THEN 'PASS' ELSE 'CHECK' END AS result
FROM checks ORDER BY n;

-- Rows without a company per table (planned exceptions: audit_log until R2, retired users
-- and investors, PPPoE packages created before the R2 package screen change)
SELECT * FROM (SELECT c.relname::text AS table_name,
                 (xpath('/row/n/text()', query_to_xml(format('SELECT count(*) AS n FROM public.%I WHERE tenant_id IS NULL', c.relname), false, true, '')))[1]::text::bigint AS without_tenant
            FROM pg_class c
            JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
            JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped
           WHERE c.relkind = 'r') b WHERE b.without_tenant > 0 ORDER BY b.without_tenant DESC;

-- Rows per company on the main tables
SELECT app.company_code_for_id(tenant_id) AS company,
       count(*) FILTER (WHERE t = 'hotspot_session')  AS hotspot_sessions,
       count(*) FILTER (WHERE t = 'trigger_payments') AS hotspot_payments,
       count(*) FILTER (WHERE t = 'network_device')   AS devices
FROM (SELECT 'hotspot_session' t, tenant_id FROM hotspot_session
      UNION ALL SELECT 'trigger_payments', tenant_id FROM trigger_payments
      UNION ALL SELECT 'network_device', tenant_id FROM network_device) x
GROUP BY 1 ORDER BY 1;
