-- =============================================================================
-- RB-4 diagnostic (read-only) — rows that violate the role/company binding invariant.
--
-- Run on prod/a clone BEFORE deploying V2026100307. Expect zero rows. Any row shown
-- must be fixed (assign a company, or retire/deactivate) before the constraint can be
-- validated; V2026100307 itself will only validate when this returns empty.
--
-- psql:  docker exec -i ibs-postgres psql -U postgres -d ibsdb -f - < scripts/db/rb4_binding_violations.sql
-- =============================================================================

\echo '--- RB-4 binding invariant violations (expect zero) ---'

SELECT u.idxno,
       u.username,
       u.role,
       u.role_key,
       u.company_id,
       u.isactive,
       u.deleted_at
  FROM users u
 WHERE u.role_key IS NOT NULL
   AND u.role_key <> 'INVESTOR'
   AND u.deleted_at IS NULL                                   -- soft-deleted accounts are exempt (V2026100401)
   AND NOT (u.isactive IS FALSE AND u.can_login IS FALSE)     -- retired accounts are exempt (V2026100401)
   AND ((u.role_key = 'SYSADMIN') <> (u.company_id IS NULL))
 ORDER BY u.role_key, u.idxno;

\echo '--- counts by role_key (context) ---'

SELECT role_key,
       count(*)                                   AS total,
       count(*) FILTER (WHERE company_id IS NULL) AS missing_company
  FROM users
 GROUP BY role_key
 ORDER BY role_key;
