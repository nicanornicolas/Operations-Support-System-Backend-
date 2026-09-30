-- R0 verification — READ-ONLY. Run in pgAdmin against production after the deploy.
-- Every row should say PASS. Any CHECK row: send the output before moving to R1.

WITH checks(n, check_name, expected, actual) AS (
  SELECT 1, 'history: baseline marker at 2026092900', 'BASELINE',
         (SELECT type FROM flyway_schema_history WHERE version = '2026092900')
  UNION ALL SELECT 2, 'history: 2026092901..04 applied successfully', '4',
         (SELECT count(*)::text FROM flyway_schema_history
           WHERE version IN ('2026092901','2026092902','2026092903','2026092904') AND success)
  UNION ALL SELECT 3, 'history: failed migrations', '0',
         (SELECT count(*)::text FROM flyway_schema_history WHERE NOT success)
  UNION ALL SELECT 4, 'old history kept as flyway_schema_history_legacy', 'true',
         (to_regclass('public.flyway_schema_history_legacy') IS NOT NULL)::text
  UNION ALL SELECT 5, 'quarantine table exists', 'true',
         (to_regclass('public._tenant_quarantine') IS NOT NULL)::text
  UNION ALL SELECT 6, 'quarantine is empty', '0',
         (SELECT count(*)::text FROM _tenant_quarantine)
  UNION ALL SELECT 7, 'schema app exists', 'true',
         (EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'app'))::text
  UNION ALL SELECT 8, 'legacy companies removed (COMPANY-001, CMPNSNSN)', '0',
         (SELECT count(*)::text FROM companies WHERE code IN ('COMPANY-001','CMPNSNSN'))
  UNION ALL SELECT 9, 'real companies intact', '3',
         (SELECT count(*)::text FROM companies WHERE code IN ('CMP-ADR-001','CMP-BDK-001','CMP-BSM-001'))
  UNION ALL SELECT 10, 'tenancy roles exist', '5',
         (SELECT count(*)::text FROM pg_roles
           WHERE rolname IN ('ibs_owner','ibs_migrator','ibs_app','ibs_radius','ibs_readonly_platform'))
  UNION ALL SELECT 11, 'ibs_app is not superuser / BYPASSRLS', 'false',
         (SELECT (rolsuper OR rolbypassrls)::text FROM pg_roles WHERE rolname = 'ibs_app')
  UNION ALL SELECT 12, 'ibs_app has SELECT/INSERT/UPDATE/DELETE on companies', '4',
         (SELECT count(DISTINCT privilege_type)::text FROM information_schema.role_table_grants
           WHERE grantee = 'ibs_app' AND table_name = 'companies'
             AND privilege_type IN ('SELECT','INSERT','UPDATE','DELETE'))
  UNION ALL SELECT 13, 'public tables (96 + new history + legacy history + quarantine)', '99',
         (SELECT count(*)::text FROM pg_tables WHERE schemaname = 'public')
  UNION ALL SELECT 14, 'schema fixes present (refunds, invoices.id, max_devices)', '3',
         (SELECT (to_regclass('public.refunds') IS NOT NULL)::int
               + (SELECT count(*) FROM information_schema.columns WHERE table_name = 'invoices' AND column_name = 'id')
               + (SELECT count(*) FROM information_schema.columns WHERE table_name = 'pppoe_packages' AND column_name = 'max_devices'))::text
)
SELECT n, check_name, expected, actual,
       CASE WHEN actual IS NOT DISTINCT FROM expected THEN 'PASS' ELSE 'CHECK' END AS result
FROM checks
ORDER BY n;

-- The full new history, for the record:
SELECT installed_rank, version, type, description, installed_on, success
FROM flyway_schema_history ORDER BY installed_rank;
