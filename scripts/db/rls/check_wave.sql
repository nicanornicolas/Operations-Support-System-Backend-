-- Proves row security on one table, as the application's own database user.
-- Run as a superuser on the REHEARSAL copy, never on production (it inserts and rolls back):
--   psql -v t=account_postings -f scripts/db/rls/check_wave.sql
-- Every line must end in "ok".
\set ON_ERROR_STOP off
\set QUIET on
\pset tuples_only on
\pset format unaligned
BEGIN;
SELECT id AS a FROM companies WHERE is_active ORDER BY code LIMIT 1 \gset
SELECT id AS b FROM companies WHERE is_active ORDER BY code OFFSET 1 LIMIT 1 \gset
SELECT count(*) AS total, count(*) FILTER (WHERE tenant_id = :'a') AS of_a, count(*) FILTER (WHERE tenant_id = :'b') AS of_b FROM :"t" \gset
SET LOCAL ROLE ibs_app;

SELECT set_config('app.tenant_id', '', true), set_config('app.scope', '', true), set_config('app.investor_id', '', true) \gset x_
SELECT :'t' || ': no company bound sees nothing: ' || CASE WHEN count(*) = 0 THEN 'ok' ELSE 'FAIL ' || count(*) END FROM :"t";

SELECT set_config('app.tenant_id', :'a', true), set_config('app.scope', 'TENANT', true) \gset x_
SELECT :'t' || ': company A sees only its own rows: ' || CASE WHEN count(*) = :of_a AND count(*) FILTER (WHERE tenant_id <> :'a') = 0 THEN 'ok' ELSE 'FAIL' END FROM :"t";
WITH u AS (UPDATE :"t" SET tenant_id = tenant_id WHERE tenant_id = :'b' RETURNING 1)
SELECT :'t' || ': company A cannot change B''s rows: ' || CASE WHEN count(*) = 0 THEN 'ok' ELSE 'FAIL' END FROM u;
WITH d AS (DELETE FROM :"t" WHERE tenant_id = :'b' RETURNING 1)
SELECT :'t' || ': company A cannot delete B''s rows: ' || CASE WHEN count(*) = 0 THEN 'ok' ELSE 'FAIL' END FROM d;

SELECT set_config('app.tenant_id', '', true), set_config('app.scope', 'PLATFORM', true) \gset x_
SELECT :'t' || ': platform scope sees every row: ' || CASE WHEN count(*) = :total THEN 'ok' ELSE 'FAIL' END FROM :"t";
WITH u AS (UPDATE :"t" SET tenant_id = tenant_id RETURNING 1)
SELECT :'t' || ': platform scope changes nothing: ' || CASE WHEN count(*) = 0 THEN 'ok' ELSE 'FAIL' END FROM u;
ROLLBACK;
