-- Payment audit 08: are M-Pesa callbacks settling payments, or is the recovery job? READ-ONLY.
-- One statement, one result, one row per day for the last 45 days.
--   by_callback          paid payments that carry a real M-Pesa receipt (a callback settled them)
--   by_recovery          paid payments with no receipt (the 2-minute status-query job settled them)
--   median_wait_seconds  time from the STK request to the payment being marked paid.
--                        Callbacks give well under a minute; the recovery job gives 2-4 minutes.
--   callbacks_logged     callbacks that reached the application and were processed without
--                        error (the audit line is written after processing).
-- Reading it:
--   by_recovery high and callbacks_logged near 0   -> callbacks are blocked or failing before
--                                                     the application finishes handling them
--   by_recovery high and callbacks_logged high     -> callbacks arrive, but after the recovery
--                                                     job has already settled the payment
WITH days AS (
  SELECT generate_series((LOCALTIMESTAMP - INTERVAL '45 days')::date, LOCALTIMESTAMP::date, INTERVAL '1 day')::date AS d
),
pay AS (
  SELECT t.datecreated::date AS d,
         count(*) FILTER (WHERE t.mpesa_receipt IS NOT NULL AND t.mpesa_receipt <> t.checkout_request_id) AS by_callback,
         count(*) FILTER (WHERE t.mpesa_receipt = t.checkout_request_id)                                  AS by_recovery,
         round((percentile_cont(0.5) WITHIN GROUP (
                 ORDER BY EXTRACT(EPOCH FROM (t.settled_at - t.datecreated)))
                 FILTER (WHERE t.settled_at IS NOT NULL))::numeric)                                       AS median_wait_seconds,
         count(*) FILTER (WHERE COALESCE(t.status, '') LIKE 'FAILED%')                                    AS failed_or_cancelled
  FROM trigger_payments t
  WHERE t.datecreated >= (LOCALTIMESTAMP - INTERVAL '45 days')::date
    AND (COALESCE(t.issuccessfull, false) OR COALESCE(t.status, '') LIKE 'FAILED%')
  GROUP BY 1
),
cb AS (
  SELECT d, sum(n) AS callbacks_logged FROM (
    SELECT access_time::date AS d, count(*) AS n FROM audit_log
     WHERE sub_module = 'Payment Callback' AND access_time >= (LOCALTIMESTAMP - INTERVAL '45 days')::date GROUP BY 1
    UNION ALL
    SELECT access_time::date, count(*) FROM platform_audit_log
     WHERE sub_module = 'Payment Callback' AND access_time >= (LOCALTIMESTAMP - INTERVAL '45 days')::date GROUP BY 1
  ) u GROUP BY d
)
SELECT days.d AS day,
       COALESCE(pay.by_callback, 0)         AS by_callback,
       COALESCE(pay.by_recovery, 0)         AS by_recovery,
       pay.median_wait_seconds,
       COALESCE(pay.failed_or_cancelled, 0) AS failed_or_cancelled,
       COALESCE(cb.callbacks_logged, 0)     AS callbacks_logged
FROM days
LEFT JOIN pay ON pay.d = days.d
LEFT JOIN cb  ON cb.d  = days.d
ORDER BY days.d DESC;
