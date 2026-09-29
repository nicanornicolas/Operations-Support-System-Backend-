-- Legacy-table usage audit (read-only). Owner decision 2026-09-26: tables that have
-- no entity or migration in this repo are KEPT until their usage is confirmed.
-- Run against staging (and later production) and paste the output into
-- docs/multitenancy/legacy-table-register.md.
--
-- Step 1 answers "has anything touched it since stats were last reset?".
-- Step 2 is a controlled observation window: record step 1, wait 7-14 days of
-- normal traffic (including a month-end), run step 1 again and diff.

-- 1. Activity counters, row counts, dependencies
WITH legacy(t) AS (VALUES
  ('access_services'),('accounts'),('customer_subscriptions'),('device_ports'),
  ('hotspot_billing_events'),('hotspot_new_sessions'),('hotspot_packages'),('hotspot_vouchers'),
  ('internet_package'),('internet_packages'),('investor_portal_sessions'),('ledger_entries'),
  ('mikrotik_command_templates'),('mikrotik_routers'),('network_devices'),
  ('notification_campaigns'),('notification_logs'),('notification_templates'),
  ('payments'),('sessions'),('vouchers'),('user_notifications'),
  ('api_idempotency_cache'),('asset_item'),('asset_item_history'),('network_ip_pool'))
SELECT l.t AS table_name,
       s.n_live_tup                       AS live_rows,
       s.seq_scan + coalesce(s.idx_scan,0) AS reads,
       s.n_tup_ins, s.n_tup_upd, s.n_tup_del,
       greatest(s.last_autoanalyze, s.last_analyze, s.last_autovacuum, s.last_vacuum) AS last_maintenance,
       (SELECT string_agg(DISTINCT c.conrelid::regclass::text, ',')
          FROM pg_constraint c WHERE c.contype = 'f' AND c.confrelid = to_regclass('public.'||l.t)) AS referenced_by,
       (SELECT string_agg(DISTINCT c.confrelid::regclass::text, ',')
          FROM pg_constraint c WHERE c.contype = 'f' AND c.conrelid = to_regclass('public.'||l.t)) AS references,
       (SELECT string_agg(DISTINCT v.relname, ',')
          FROM pg_depend d JOIN pg_rewrite r ON r.oid = d.objid JOIN pg_class v ON v.oid = r.ev_class
         WHERE d.refobjid = to_regclass('public.'||l.t) AND v.oid <> d.refobjid) AS used_by_views,
       (SELECT string_agg(tg.tgname, ',') FROM pg_trigger tg
         WHERE tg.tgrelid = to_regclass('public.'||l.t) AND NOT tg.tgisinternal) AS triggers
FROM legacy l
LEFT JOIN pg_stat_user_tables s ON s.relname = l.t AND s.schemaname = 'public'
ORDER BY reads DESC NULLS LAST, l.t;

-- 2. When were the counters above last reset? (activity is "since" this timestamp)
SELECT stats_reset FROM pg_stat_database WHERE datname = current_database();

-- 3. Which database users/applications are connected right now (non-IBS clients
--    touching these tables would show up here with a different application_name)
SELECT usename, application_name, client_addr, count(*)
FROM pg_stat_activity WHERE datname = current_database()
GROUP BY 1, 2, 3 ORDER BY 4 DESC;

-- 4. Functions/procedures in the database that mention a legacy table
SELECT p.proname, l.t
FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace AND n.nspname NOT IN ('pg_catalog','information_schema')
JOIN (VALUES ('hotspot_new_sessions'),('ledger_entries'),('mikrotik_routers'),('vouchers'),
             ('payments'),('sessions'),('accounts'),('notification_logs')) l(t)
  ON p.prosrc ~ ('\m' || l.t || '\M');
