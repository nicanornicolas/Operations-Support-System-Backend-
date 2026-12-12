-- 19: Do the tables mogada's bulk alerts module reads exist on this database?  READ-ONLY, one statement.
-- One row per table the code expects. exists = 'NO' means no migration has created it here, and the
-- module's scheduled jobs (every 5 s, on by default) would fail on every run after the merge.
SELECT t.name AS table_name,
       CASE WHEN to_regclass('public.' || t.name) IS NULL THEN 'NO' ELSE 'yes' END AS exists,
       (SELECT count(*) FROM information_schema.columns c
         WHERE c.table_schema = 'public' AND c.table_name = t.name) AS columns
  FROM (VALUES ('bulk_alert_main'), ('bulk_alert_batches'), ('bulk_alert_logs'), ('bulk_alert_optouts'),
               ('bulk_alert_setup'), ('bulk_alert_types'), ('bulk_alert_watermarks')) AS t(name)
 ORDER BY 2, 1;
