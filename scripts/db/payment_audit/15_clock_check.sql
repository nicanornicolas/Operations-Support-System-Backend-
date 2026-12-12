-- Audit 15: do all parts of the system agree on what time it is? READ-ONLY.
-- One statement, one result, three sections.
--   CLOCK   what this database session thinks the time and zone are, and any zone set
--           specially for a database or a login (the application logs in as ibs_app)
--   NEWEST  the newest record in each busy table and how old it is. On a live system each
--           should be seconds or minutes old. About +3h or -3h means that writer is on a
--           different clock. A negative age means a record dated in the future.
--   PAIR    for the last 24 hours, the typical gap between two times that belong to the
--           same event. Each should be small and never negative. Near 10800 seconds
--           (3 hours) in either direction is a zone mismatch between two writers.
SELECT * FROM (
  SELECT 1 AS ord, 'CLOCK' AS section, 'session time zone' AS item, current_setting('TimeZone') AS value, NULL::text AS note
  UNION ALL SELECT 2, 'CLOCK', 'now, as this session shows it', to_char(now(), 'YYYY-MM-DD HH24:MI:SS TZH'), 'should read Nairobi time, +03'
  UNION ALL SELECT 3, 'CLOCK', 'now in Nairobi', to_char(now() AT TIME ZONE 'Africa/Nairobi', 'YYYY-MM-DD HH24:MI:SS'), NULL
  UNION ALL SELECT 4, 'CLOCK', 'zone set for ' || COALESCE('login ' || r.rolname, 'every login') || COALESCE(' on database ' || d.datname, ''),
         array_to_string(s.setconfig, ', '), 'only lines that mention TimeZone matter'
    FROM pg_db_role_setting s LEFT JOIN pg_roles r ON r.oid = s.setrole LEFT JOIN pg_database d ON d.oid = s.setdatabase
   WHERE array_to_string(s.setconfig, ',') ILIKE '%timezone%'
  UNION ALL
  SELECT 10, 'NEWEST', n.item, to_char(n.newest, 'YYYY-MM-DD HH24:MI:SS'),
         'age ' || round(EXTRACT(EPOCH FROM ((now() AT TIME ZONE 'Africa/Nairobi') - n.newest))) || ' s'
  FROM (
    SELECT 'payment requested (trigger_payments.datecreated)' AS item, max(datecreated) AS newest FROM trigger_payments
    UNION ALL SELECT 'payment confirmed (trigger_payments.settled_at)', max(settled_at) FROM trigger_payments
    UNION ALL SELECT 'session started (hotspot_session.started_at)', max(started_at) FROM hotspot_session WHERE session_status IN ('ACTIVE','DISCONNECTED','EXPIRED')
    UNION ALL SELECT 'session redeemed (hotspot_session.redeemed_at)', max(redeemed_at AT TIME ZONE 'Africa/Nairobi') FROM hotspot_session
    UNION ALL SELECT 'router reported a start (radacct.acctstarttime)', max(acctstarttime) FROM radacct
    UNION ALL SELECT 'router reported an update (radacct.acctupdatetime)', max(acctupdatetime) FROM radacct
    UNION ALL SELECT 'router asked to log someone in (radpostauth.authdate)', max(authdate AT TIME ZONE 'Africa/Nairobi') FROM radpostauth
    UNION ALL SELECT 'ledger entry dated (account_postings.occurred_at)', max(occurred_at) FROM account_postings
    UNION ALL SELECT 'ledger entry written (account_postings.created_at)', max(created_at) FROM account_postings
    UNION ALL SELECT 'staff action logged (audit_log.access_time)', max(access_time) FROM audit_log
    UNION ALL SELECT 'router health check (router_health_snapshots.created_at)', max(created_at AT TIME ZONE 'Africa/Nairobi') FROM router_health_snapshots
  ) n
  UNION ALL
  SELECT 20, 'PAIR', p.item, 'median ' || round(p.med) || ' s   (lowest ' || round(p.lo) || ', highest ' || round(p.hi) || ')', p.n || ' events'
  FROM (
    SELECT 'payment requested -> confirmed' AS item, count(*) AS n,
           percentile_cont(0.5) WITHIN GROUP (ORDER BY EXTRACT(EPOCH FROM (settled_at - datecreated))) AS med,
           min(EXTRACT(EPOCH FROM (settled_at - datecreated))) AS lo, max(EXTRACT(EPOCH FROM (settled_at - datecreated))) AS hi
      FROM trigger_payments WHERE settled_at IS NOT NULL AND datecreated > (now() AT TIME ZONE 'Africa/Nairobi') - INTERVAL '24 hours'
    UNION ALL
    SELECT 'payment confirmed -> session started', count(*),
           percentile_cont(0.5) WITHIN GROUP (ORDER BY EXTRACT(EPOCH FROM (hs.started_at - tp.settled_at))),
           min(EXTRACT(EPOCH FROM (hs.started_at - tp.settled_at))), max(EXTRACT(EPOCH FROM (hs.started_at - tp.settled_at)))
      FROM trigger_payments tp JOIN hotspot_session hs ON hs.id = tp.session_id
     WHERE tp.settled_at > (now() AT TIME ZONE 'Africa/Nairobi') - INTERVAL '24 hours' AND hs.started_at IS NOT NULL
    UNION ALL
    SELECT 'session started -> same moment stored with a zone (redeemed_at)', count(*),
           percentile_cont(0.5) WITHIN GROUP (ORDER BY EXTRACT(EPOCH FROM ((redeemed_at AT TIME ZONE 'Africa/Nairobi') - started_at))),
           min(EXTRACT(EPOCH FROM ((redeemed_at AT TIME ZONE 'Africa/Nairobi') - started_at))),
           max(EXTRACT(EPOCH FROM ((redeemed_at AT TIME ZONE 'Africa/Nairobi') - started_at)))
      FROM hotspot_session WHERE redeemed_at > now() - INTERVAL '24 hours' AND started_at IS NOT NULL AND payment_id IS NOT NULL
    UNION ALL
    SELECT 'session started -> router first reported it', count(*),
           percentile_cont(0.5) WITHIN GROUP (ORDER BY EXTRACT(EPOCH FROM (f.first_start - hs.started_at))),
           min(EXTRACT(EPOCH FROM (f.first_start - hs.started_at))), max(EXTRACT(EPOCH FROM (f.first_start - hs.started_at)))
      FROM hotspot_session hs
      JOIN LATERAL (SELECT min(r.acctstarttime) AS first_start FROM radacct r
                     WHERE r.acctstarttime > hs.started_at - INTERVAL '4 hours'
                       AND (r.username = hs.voucher_code OR upper(r.username) = upper(hs.mac_address))) f ON f.first_start IS NOT NULL
     WHERE hs.started_at > (now() AT TIME ZONE 'Africa/Nairobi') - INTERVAL '24 hours' AND hs.payment_id IS NOT NULL
    UNION ALL
    SELECT 'payment confirmed -> ledger entry dated', count(*),
           percentile_cont(0.5) WITHIN GROUP (ORDER BY EXTRACT(EPOCH FROM (ap.occurred_at - tp.settled_at))),
           min(EXTRACT(EPOCH FROM (ap.occurred_at - tp.settled_at))), max(EXTRACT(EPOCH FROM (ap.occurred_at - tp.settled_at)))
      FROM trigger_payments tp JOIN account_postings ap ON ap.source_id = tp.id AND ap.account_code = '1110'
     WHERE tp.settled_at > (now() AT TIME ZONE 'Africa/Nairobi') - INTERVAL '24 hours'
    UNION ALL
    SELECT 'ledger entry dated -> written', count(*),
           percentile_cont(0.5) WITHIN GROUP (ORDER BY EXTRACT(EPOCH FROM (created_at - occurred_at))),
           min(EXTRACT(EPOCH FROM (created_at - occurred_at))), max(EXTRACT(EPOCH FROM (created_at - occurred_at)))
      FROM account_postings WHERE occurred_at > (now() AT TIME ZONE 'Africa/Nairobi') - INTERVAL '24 hours' AND created_at IS NOT NULL
    UNION ALL
    SELECT 'router report interval (should be about +300)', count(*),
           percentile_cont(0.5) WITHIN GROUP (ORDER BY acctinterval), min(acctinterval), max(acctinterval)
      FROM radacct WHERE acctupdatetime > (now() AT TIME ZONE 'Africa/Nairobi') - INTERVAL '24 hours' AND acctinterval IS NOT NULL
  ) p
) x ORDER BY ord, item;
