-- Payment audit 11: the shape of the phone numbers prompts were sent to. READ-ONLY.
-- One statement, one result. Two sections:
--   SHAPE rows   last 30 days, every prompt grouped by how the stored number looks and how
--                it ended. A correct number is 12 digits starting 2547 or 2541.
--   TEST rows    every prompt on 11 October between 08:30 and 09:30, newest first, so the
--                08:55 test can be picked out. Numbers are masked except the last 3 digits.
SELECT * FROM (
  SELECT 'SHAPE' AS section,
         CASE WHEN t.customer_number ~ '^254[17][0-9]{8}$' THEN 'correct: 254 + 9 digits'
              WHEN t.customer_number ~ '[^0-9]' THEN 'has spaces or other characters'
              WHEN t.customer_number ~ '^254' THEN 'starts 254 but wrong length (' || length(t.customer_number) || ')'
              WHEN t.customer_number ~ '^[17][0-9]{8}$' THEN 'missing the leading 0 or 254'
              ELSE 'other (' || length(t.customer_number) || ' digits, starts ' || left(t.customer_number, 3) || ')' END AS number_or_shape,
         CASE WHEN COALESCE(t.issuccessfull, false) THEN 'PAID' ELSE left(COALESCE(t.status, '(null)'), 50) END AS outcome,
         NULL::text AS company, count(*) AS prompts, NULL::text AS package, NULL::int AS seconds_to_answer,
         to_char(max(t.datecreated), 'MM-DD HH24:MI') AS at
  FROM trigger_payments t
  WHERE t.datecreated >= LOCALTIMESTAMP - INTERVAL '30 days'
  GROUP BY 2, 3
  UNION ALL
  SELECT 'TEST',
         repeat('*', GREATEST(length(t.customer_number) - 3, 0)) || right(t.customer_number, 3)
           || '  (' || length(t.customer_number) || ' chars, starts ' || left(t.customer_number, 4) || ')',
         CASE WHEN COALESCE(t.issuccessfull, false) THEN 'PAID' ELSE left(COALESCE(t.status, '(null)'), 50) END,
         t.company_id, 1, np.package_name,
         CAST(EXTRACT(EPOCH FROM (t.updated_at - t.datecreated)) AS int),
         to_char(t.datecreated, 'MM-DD HH24:MI:SS')
  FROM trigger_payments t LEFT JOIN net_packages np ON np.idxno = t.package_id
  WHERE t.datecreated >= TIMESTAMP '2026-10-11 08:30' AND t.datecreated < TIMESTAMP '2026-10-11 09:30'
) x
ORDER BY section, CASE WHEN section = 'SHAPE' THEN number_or_shape END, prompts DESC, at DESC;
