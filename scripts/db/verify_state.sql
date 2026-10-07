-- Current-state check — READ-ONLY. Run in pgAdmin against production and send all results.
-- It answers the questions that decide the order of the R2 + RBAC work (2026-10-04).
-- Statements are independent; if one errors (object not there yet), note it and run the next.

-- 1. Migration state: highest version, failures, and the RBAC / post-R1 migrations
SELECT max(version) AS highest, count(*) FILTER (WHERE NOT success) AS failed FROM flyway_schema_history;
SELECT version, description, installed_on::date, success FROM flyway_schema_history
 WHERE version >= '2026093007' ORDER BY installed_rank;

-- 2. Roles and who holds them (role_key exists from V2026100302)
SELECT role_code, role_key, name FROM roles ORDER BY idxno;
SELECT role, role_key, app.company_code_for_id(tenant_id) AS company, company_id AS legacy_company,
       isactive, can_login, (investor_id IS NOT NULL) AS linked_investor, count(*)
  FROM users WHERE deleted_at IS NULL
 GROUP BY 1, 2, 3, 4, 5, 6, 7 ORDER BY 1, 3;

-- 3. Binding rule (SYSADMIN no company; tenant roles exactly one; INVESTOR exempt): validated?
SELECT conname, convalidated FROM pg_constraint WHERE conname = 'chk_platform_role_no_company';
SELECT idxno, username, role, role_key, company_id, isactive, can_login
  FROM users
 WHERE role_key IS NOT NULL AND role_key <> 'INVESTOR'
   AND deleted_at IS NULL AND NOT (isactive IS FALSE AND can_login IS FALSE)   -- retired/deleted are exempt
   AND (role_key = 'SYSADMIN') <> (company_id IS NULL);          -- rows that break the rule

-- 4. M6b watch: tables holding rows without a company (planned exceptions: audit_log,
--    pppoe_packages, and users that are investors or retired accounts)
SELECT * FROM (
  SELECT c.relname::text AS table_name,
         (xpath('/row/n/text()', query_to_xml(format(
            'SELECT count(*) AS n FROM public.%I WHERE tenant_id IS NULL', c.relname), false, true, '')))[1]::text::bigint AS without_tenant
    FROM pg_class c
    JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
    JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped
   WHERE c.relkind = 'r') b
 WHERE b.without_tenant > 0 ORDER BY b.without_tenant DESC;
SELECT 'users without company that are neither investor nor retired' AS check_name, count(*)
  FROM users
 WHERE tenant_id IS NULL AND deleted_at IS NULL AND role_key IS DISTINCT FROM 'INVESTOR'
   AND (isactive IS NOT FALSE OR can_login IS NOT FALSE);

-- 4b. Tables whose company column is not mandatory yet (after V2026100603: expected none;
--     "users" is governed by the rule chk_users_company_required instead)
SELECT c.relname::text AS table_not_mandatory
  FROM pg_class c
  JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
  JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped AND NOT a.attnotnull
 WHERE c.relkind IN ('r', 'p') AND c.relname <> 'users' AND c.relname NOT LIKE '\_%'
   -- optional by design: evidence for a reference that matches no payment has no company
   AND c.relname NOT IN ('mpesa_transaction_status_audit', 'payment_gateway_events')
 ORDER BY 1;
SELECT 'users company rule in place' AS check_name, count(*)
  FROM pg_constraint WHERE conname = 'chk_users_company_required' AND convalidated;

-- 5. Quarantine and company-aware keys
SELECT status, reason, source_table, count(*) FROM _tenant_quarantine GROUP BY 1, 2, 3 ORDER BY 1, 4 DESC;
SELECT count(*) FILTER (WHERE convalidated) AS validated, count(*) FILTER (WHERE NOT convalidated) AS not_validated
  FROM pg_constraint WHERE conname LIKE 'fk\_%\_tenant';

-- 6. RBAC catalog readiness for SHADOW / ENFORCE
SELECT (SELECT count(*) FROM menu_items WHERE is_active)                                  AS active_menus,
       (SELECT count(*) FROM menu_items WHERE is_active AND permission_key IS NULL)       AS menus_without_key,
       (SELECT count(*) FROM role_menu_permissions)                                       AS permission_rows,
       (SELECT count(*) FROM tenant_role_permissions)                                     AS tenant_overrides,
       (SELECT count(*) FROM role_assignable)                                             AS assignable_pairs;

-- 7. Company slugs and SYSADMIN accounts
SELECT code, name, slug, is_active FROM companies ORDER BY code;
SELECT idxno, username, locked, accesstime FROM apiuser ORDER BY idxno;
