-- Audit 09: how much space session records take, and how many are finished. READ-ONLY.
-- One statement, one result. This is the evidence for the "delete ended sessions" decision.
--   radacct           one row per connection the router reported (traffic, start, stop)
--   hotspot_session   one row per purchase or voucher (links the payment to the device)
-- "leftover open" = the router never sent a stop and has been silent for over 24 hours.
SELECT * FROM (
  SELECT 1 AS ord, 'radacct: all rows' AS item, count(*)::text AS records,
         pg_size_pretty(pg_total_relation_size('radacct')) AS size_on_disk,
         to_char(min(acctstarttime), 'YYYY-MM-DD') AS oldest FROM radacct
  UNION ALL
  SELECT 2, 'radacct: ended', count(*)::text, NULL, to_char(min(acctstarttime), 'YYYY-MM-DD')
  FROM radacct WHERE acctstoptime IS NOT NULL
  UNION ALL
  SELECT 3, 'radacct: ended more than 90 days ago', count(*)::text, NULL, to_char(min(acctstarttime), 'YYYY-MM-DD')
  FROM radacct WHERE acctstoptime < LOCALTIMESTAMP - INTERVAL '90 days'
  UNION ALL
  SELECT 4, 'radacct: leftover open (silent over 24 hours)', count(*)::text, NULL, to_char(min(acctstarttime), 'YYYY-MM-DD')
  FROM radacct WHERE acctstoptime IS NULL
    AND COALESCE(acctupdatetime, acctstarttime) < LOCALTIMESTAMP - INTERVAL '24 hours'
  UNION ALL
  SELECT 5, 'radacct: open and reporting in the last 24 hours', count(*)::text, NULL, NULL
  FROM radacct WHERE acctstoptime IS NULL
    AND COALESCE(acctupdatetime, acctstarttime) >= LOCALTIMESTAMP - INTERVAL '24 hours'
  UNION ALL
  SELECT 10, 'hotspot_session: all rows', count(*)::text,
         pg_size_pretty(pg_total_relation_size('hotspot_session')), to_char(min(created_at), 'YYYY-MM-DD')
  FROM hotspot_session
  UNION ALL
  SELECT 11, 'hotspot_session: expired or ended, linked to a payment', count(*)::text, NULL, to_char(min(created_at), 'YYYY-MM-DD')
  FROM hotspot_session
  WHERE payment_id IS NOT NULL AND (expires_at < LOCALTIMESTAMP OR ended_at IS NOT NULL)
  UNION ALL
  SELECT 12, 'hotspot_session: expired or ended, no payment (vouchers, abandoned)', count(*)::text, NULL, to_char(min(created_at), 'YYYY-MM-DD')
  FROM hotspot_session
  WHERE payment_id IS NULL AND (expires_at < LOCALTIMESTAMP OR ended_at IS NOT NULL)
  UNION ALL
  SELECT 20, 'whole database', NULL, pg_size_pretty(pg_database_size(current_database())), NULL
) x ORDER BY ord;
